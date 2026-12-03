package com.yanxu.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.math.BigDecimal
import java.util.UUID

/** A purchase is a cumulative target, never a toggle or an amount to add on retry. */
data class ShoppingPurchaseCommand(val desiredState:Boolean,val quantity:String,val actualUnitPrice:String?,val expectedVersion:Long,val operationKey:String)
data class ShoppingDraft(val quantity:String,val price:String,val expectedVersion:Long?=null)
enum class ShoppingSyncPhase { SUBMITTING, UNKNOWN, FAILED }
data class ShoppingPendingPurchase(val line:ShoppingLine,val command:ShoppingPurchaseCommand,val phase:ShoppingSyncPhase,val message:String="")
data class ShoppingJournalSnapshot(val pending:List<ShoppingPendingPurchase> = emptyList(),val drafts:Map<Long,ShoppingDraft> = emptyMap())
interface ShoppingPurchaseJournal {
    fun read():ShoppingJournalSnapshot
    suspend fun write(value:ShoppingJournalSnapshot)
}
data class ShoppingPurchaseState(val shopping:ShoppingData?=null,val pending:Map<Long,ShoppingPendingPurchase> = emptyMap(),val drafts:Map<Long,ShoppingDraft> = emptyMap(),val refreshing:Boolean=false,val error:String?=null,val receipt:String?=null,val receiptSequence:Long=0,val storageBlocked:Boolean=false,
    val householdUpdates: Set<Long> = emptySet()) {
    val unresolved get()=storageBlocked||householdUpdates.isNotEmpty()||pending.values.any{it.phase!=ShoppingSyncPhase.FAILED}
}

object ShoppingPurchaseRules {
    private val zero=BigDecimal.ZERO
    fun suggested(line:ShoppingLine):String {
        val total=line.suggestedPurchaseQuantity.toBigDecimalOrNull()
        val bought=line.bought?.toBigDecimalOrNull()?:zero
        return (total?.takeIf{it>bought} ?: bought.add(positiveNumber(line.quantity,"待购数量"))).stripTrailingZeros().toPlainString()
    }
    fun price(value:String,label:String="实际单价"):BigDecimal? {
        val amount=nonNegativeNumber(value,label)
        require(amount==null || (amount<=BigDecimal("99999999.9999") && amount.stripTrailingZeros().scale()<=4)){"${label}最多支持四位小数，且不能超过 99,999,999.9999 元"}
        return amount
    }
    fun command(line:ShoppingLine,quantity:String,price:String,key:String=UUID.randomUUID().toString()):ShoppingPurchaseCommand {
        val target=quantity.toBigDecimalOrNull()?:throw IllegalArgumentException("请输入有效的累计已购数量")
        require(target>=zero && target<=BigDecimal("99999999999.999") && target.stripTrailingZeros().scale()<=3){"数量不能为负数，且最多支持三位小数"}
        val bought=line.bought?.toBigDecimalOrNull()?:zero
        val actual=ShoppingPurchaseRules.price(price)
        if(target>bought)require(line.canPurchase){line.purchaseReason.ifBlank{"当前不能追加购买，请刷新本餐状态"}}
        if(target<bought) {
            if(target.compareTo(zero)==0)require(line.canUndo){line.undoReason.ifBlank{"这项采购不能全部撤回"}}
            require(line.consumedQuantity!=null){line.undoReason.ifBlank{"旧采购缺少消耗记录，不能更改数量"}}
            val reversible=line.reversibleQuantity.toBigDecimalOrNull()?:zero
            require(bought.subtract(target)<=reversible){"最多可撤回 ${numberText(line.reversibleQuantity)} ${line.unit}，累计数量不能低于已消耗量"}
        }
        require(target>zero || bought>zero){"购买数量必须大于零"}
        return ShoppingPurchaseCommand(target>zero,target.stripTrailingZeros().toPlainString(),if(target>zero)actual?.stripTrailingZeros()?.toPlainString()else null,line.version,key)
    }
}

/** Persist commands before sending; only a confirmed response can move a row to bought. */
class ShoppingPurchaseCoordinator(private val mealId:Long,private val repository:FoodRepository,private val scope:CoroutineScope,private val journal:ShoppingPurchaseJournal,private val onConfirmed:()->Unit={}) {
    private var storageError:String?=null
    private val restored=try{journal.read()}catch(_:Exception){storageError="设备上的采购恢复记录暂时无法读取。请保留应用数据，重新打开此页后核实记录";ShoppingJournalSnapshot()}
    private val mutable=MutableStateFlow(ShoppingPurchaseState(error=storageError,storageBlocked=storageError!=null,pending=restored.pending.associate{item->item.line.id to if(item.phase==ShoppingSyncPhase.SUBMITTING)item.copy(phase=ShoppingSyncPhase.UNKNOWN,message="上次提交的结果待核实，原操作已保留")else item},drafts=restored.drafts))
    val state:StateFlow<ShoppingPurchaseState> = mutable
    private val journalLock=Mutex()
    private val active=mutableSetOf<Long>()
    private var resumed=false

    fun sync(value:ShoppingData?) {
        if(value!=null && (mutable.value.shopping==null || value.mealVersion>=mutable.value.shopping!!.mealVersion))
            mutable.value=mutable.value.copy(shopping=value)
    }
    fun resume() {
        if(resumed)return
        resumed=true
        mutable.value.pending.values.filter{it.phase!=ShoppingSyncPhase.FAILED}.forEach{verify(it.line.id)}
    }
    fun draft(line:ShoppingLine,forPending:Boolean)=mutable.value.drafts[line.id] ?: mutable.value.pending[line.id]?.command?.let{ShoppingDraft(it.quantity,it.actualUnitPrice.orEmpty(),it.expectedVersion)} ?: ShoppingDraft(if(forPending)ShoppingPurchaseRules.suggested(line)else numberText(line.bought),line.actualPrice.orEmpty(),line.version)
    fun edit(lineId:Long,value:ShoppingDraft) {
        if(mutable.value.storageBlocked||isUnresolved(lineId))return
        mutable.value=mutable.value.copy(drafts=mutable.value.drafts+(lineId to value))
        scope.launch{try{persist()}catch(e:CancellationException){throw e}catch(_:Exception){mutable.value=mutable.value.copy(error="草稿暂时无法保存到设备，请保持此页打开后重试")}}
    }
    fun acknowledgeLatest(line:ShoppingLine) {
        if(isUnresolved(line.id)||mutable.value.storageBlocked)return
        val old=mutable.value.drafts[line.id]?:return
        mutable.value=mutable.value.copy(drafts=mutable.value.drafts+(line.id to old.copy(expectedVersion=line.version)),pending=mutable.value.pending-line.id,error=null)
        scope.launch{persistQuietly()}
    }
    fun buy(line:ShoppingLine) {
        try{submit(line,ShoppingPurchaseRules.suggested(line),"")}catch(e:IllegalArgumentException){mutable.value=mutable.value.copy(error=e.message)}
    }
    fun useHouseholdStock(line: ShoppingLine): Boolean {
        if (line.requiredQuantity == null || mutable.value.storageBlocked || isUnresolved(line.id) || !active.add(line.id)) return false
        mutable.value = mutable.value.copy(householdUpdates = mutable.value.householdUpdates + line.id, error = null, receipt = null)
        scope.launch {
            var saved = false
            try {
                // Every device uses the same key for this exact gap, including after a lost response or restart.
                repository.useHouseholdStock(line, "home-${mealId}-${line.id}-${line.version}")
                saved = true
                sync(repository.shopping(mealId))
                val state = mutable.value
                mutable.value = state.copy(drafts = state.drafts - line.id, pending = state.pending - line.id,
                    receipt = "${line.name}已从家中备好", receiptSequence = state.receiptSequence + 1)
                persistQuietly()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutable.value = mutable.value.copy(error = if (saved) "家中库存已记下，请刷新清单" else shoppingError(error))
            } finally {
                active.remove(line.id)
                mutable.value = mutable.value.copy(householdUpdates = mutable.value.householdUpdates - line.id)
                onConfirmed()
            }
        }
        return true
    }
    fun undo(line:ShoppingLine)=submit(line,"0","")
    fun submit(line:ShoppingLine,quantity:String,price:String,expectedVersion:Long=line.version):Boolean {
        if(mutable.value.storageBlocked||isUnresolved(line.id)||line.id in active)return false
        val intended=line.copy(version=expectedVersion)
        val command=try{ShoppingPurchaseRules.command(intended,quantity,price)}catch(e:IllegalArgumentException){
            mutable.value=mutable.value.copy(error=e.message,drafts=mutable.value.drafts+(line.id to ShoppingDraft(quantity,price,expectedVersion)))
            return false
        }
        mutable.value=mutable.value.copy(pending=mutable.value.pending+(line.id to ShoppingPendingPurchase(intended,command,ShoppingSyncPhase.SUBMITTING)),drafts=mutable.value.drafts+(line.id to ShoppingDraft(quantity,price,expectedVersion)),error=null,receipt=null)
        send(line.id)
        return true
    }
    fun dismissFailure(lineId:Long) {
        if(mutable.value.pending[lineId]?.phase!=ShoppingSyncPhase.FAILED)return
        mutable.value=mutable.value.copy(pending=mutable.value.pending-lineId)
        scope.launch{persistQuietly()}
    }
    fun clearError(){mutable.value=mutable.value.copy(error=storageError)}
    fun refresh() {
        if(mutable.value.refreshing)return
        mutable.value=mutable.value.copy(refreshing=true,error=storageError)
        scope.launch {
            try{sync(repository.shopping(mealId))}
            catch(e:CancellationException){throw e}
            catch(e:Exception){mutable.value=mutable.value.copy(error=shoppingError(e))}
            finally{mutable.value=mutable.value.copy(refreshing=false)}
        }
    }
    fun retryOriginal(lineId:Long) {
        val item=mutable.value.pending[lineId]?:return
        if(item.phase!=ShoppingSyncPhase.UNKNOWN||lineId in active)return
        // Keep all parameters, including expectedVersion, byte-for-byte equivalent.
        send(lineId)
    }
    fun verify(lineId:Long) {
        val item=mutable.value.pending[lineId]?:return
        if(item.phase==ShoppingSyncPhase.FAILED||!active.add(lineId))return
        setPending(item.copy(phase=ShoppingSyncPhase.SUBMITTING,message="正在核实上次操作"))
        scope.launch {
            var committed=false
            try {
                repository.purchaseOperation(mealId,item.command.operationKey)
                committed=true
                // Receipt snapshots may predate other purchases. Always read the current list.
                val latest=repository.shopping(mealId)
                confirm(item,latest)
            }catch(e:CancellationException){throw e}
            catch(e:Exception) {
                val message=if(committed)"已确认上次提交成功，清单待刷新；请再次查询结果"else if(e is ApiException&&e.status==404)"尚未查到已提交回执。可重试原操作，不会重复入库"else "结果仍待核实，原操作和输入已保留。${shoppingError(e)}"
                setPending(item.copy(phase=ShoppingSyncPhase.UNKNOWN,message=message));persistQuietly()
            }finally{active.remove(lineId)}
        }
    }
    private fun send(lineId:Long) {
        val item=mutable.value.pending[lineId]?:return
        if(!active.add(lineId))return
        setPending(item.copy(phase=ShoppingSyncPhase.SUBMITTING,message=if(item.command.desiredState)"正在保存购买记录"else"正在撤回未消耗采购"))
        scope.launch {
            var attempted=false
            var committed=false
            try {
                persist()
                attempted=true
                repository.setPurchased(mealId,lineId,item.command)
                committed=true
                setPending(item.copy(phase=ShoppingSyncPhase.SUBMITTING,message="已保存，正在更新当前清单"))
                // Same-key PUT retries return their original receipt, not necessarily current inventory.
                confirm(item,repository.shopping(mealId))
            }catch(e:CancellationException){throw e}
            catch(e:Exception) {
                val knownFailure=(!attempted && item.phase!=ShoppingSyncPhase.UNKNOWN) || (!committed && e is ApiException && e.status in 400..499 && e.status !in listOf(408,429))
                setPending(item.copy(phase=if(knownFailure)ShoppingSyncPhase.FAILED else ShoppingSyncPhase.UNKNOWN,message=if(knownFailure)shoppingError(e)else if(committed)"已保存，当前清单待刷新；请查询结果，原操作已保留"else "结果待核实，暂不重复购买；输入已保留。${shoppingError(e)}"))
                persistQuietly()
                if(knownFailure)refresh()
            }finally{active.remove(lineId)}
        }
    }
    private suspend fun confirm(item:ShoppingPendingPurchase,latest:ShoppingData) {
        sync(latest)
        val old=mutable.value
        mutable.value=old.copy(pending=old.pending-item.line.id,drafts=old.drafts-item.line.id,error=null,receipt=if(!item.command.desiredState)"${item.line.name}已撤回，库存已同步"else if(item.line.bought?.toBigDecimalOrNull()==item.command.quantity.toBigDecimalOrNull())"${item.line.name}的购买信息已保存"else "${item.line.name}已记录 ${numberText(item.command.quantity)} ${item.line.unit}",receiptSequence=old.receiptSequence+1)
        persistQuietly()
        onConfirmed()
    }
    private fun isUnresolved(id:Long)=mutable.value.pending[id]?.phase?.let{it!=ShoppingSyncPhase.FAILED}==true
    private fun setPending(item:ShoppingPendingPurchase){mutable.value=mutable.value.copy(pending=mutable.value.pending+(item.line.id to item))}
    private suspend fun persist()=journalLock.withLock{journal.write(ShoppingJournalSnapshot(mutable.value.pending.values.toList(),mutable.value.drafts))}
    private suspend fun persistQuietly(){try{persist()}catch(e:CancellationException){throw e}catch(_:Exception){mutable.value=mutable.value.copy(error="设备存储暂不可用。请联网核实已保存的采购状态")}}
}

private fun shoppingError(e:Throwable):String=when(e){
    is java.net.SocketTimeoutException->"连接超时"
    is java.net.ConnectException,is java.net.UnknownHostException->"暂时无法连接服务，请检查网络"
    else->userMessage(e.message, "操作未完成，请重试")
}
