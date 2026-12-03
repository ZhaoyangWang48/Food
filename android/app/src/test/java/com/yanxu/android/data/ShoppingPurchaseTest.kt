package com.yanxu.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

@OptIn(ExperimentalCoroutinesApi::class)
class ShoppingPurchaseTest {
    private fun line(id:Long=7,bought:String?=null)=ShoppingLine(id,id,"番茄","蔬菜","60","克","0.006","来源","",bought!=null,bought,null,version=4,canPurchase=true,canUndo=bought!=null,reversibleQuantity=bought?:"0",consumedQuantity="0",suggestedPurchaseQuantity=if(bought==null)"60"else"100")
    private fun list(version:Long=4,pending:List<ShoppingLine> = listOf(line()),bought:List<ShoppingLine> = emptyList())=ShoppingData(2,if(pending.isEmpty())"COMPLETED"else"OPEN",pending,null,0,false,bought,version)

    @Test fun partialPurchaseUsesServerCumulativeSuggestionAndNeverCopiesReferencePrice() {
        val partial=line(bought="40")
        val command=ShoppingPurchaseRules.command(partial,ShoppingPurchaseRules.suggested(partial),"","stable-key")
        assertEquals("100",command.quantity)
        assertEquals(4L,command.expectedVersion)
        assertNull(command.actualUnitPrice)
        assertEquals("0.006",partial.estimate)
    }
    @Test fun pricesMatchDatabasePrecisionWithoutRoundingUserInput() {
        assertEquals("0.0057",ShoppingPurchaseRules.command(line(),"60","0.0057").actualUnitPrice)
        assertTrue(runCatching{ShoppingPurchaseRules.command(line(),"60","0.00001")}.isFailure)
        assertTrue(runCatching{ShoppingPurchaseRules.command(line(),"60","100000000")}.isFailure)
        assertTrue(runCatching{ShoppingPurchaseRules.price("-1","估价")}.isFailure)
        assertNull(ShoppingPurchaseRules.price(""))
    }
    @Test fun partialConsumptionAllowsOnlyUnconsumedReduction() {
        val consumed=line(bought="100").copy(canUndo=false,undoReason="已有消耗",consumedQuantity="70",reversibleQuantity="30")
        assertEquals("70",ShoppingPurchaseRules.command(consumed,"70","2").quantity)
        assertTrue(runCatching{ShoppingPurchaseRules.command(consumed,"0","")}.isFailure)
        assertTrue(runCatching{ShoppingPurchaseRules.command(consumed,"69.999","")}.isFailure)
        assertTrue(runCatching{ShoppingPurchaseRules.command(consumed,"70.0001","")}.isFailure)
    }
    @Test fun unknownLegacyConsumptionAllowsPriceOnly() {
        val legacy=line(bought="40").copy(canPurchase=false,canUndo=false,consumedQuantity=null,reversibleQuantity="0")
        val command=ShoppingPurchaseRules.command(legacy,"40","3.50")
        assertEquals("3.5",command.actualUnitPrice)
        assertTrue(runCatching{ShoppingPurchaseRules.command(legacy,"39","")}.isFailure)
        assertTrue(runCatching{ShoppingPurchaseRules.command(legacy,"41","")}.isFailure)
        assertTrue(runCatching{ShoppingPurchaseRules.command(legacy,"0","")}.isFailure)
    }
    @Test fun doubleTapCannotCreateTwoCommandsAndJournalPrecedesNetwork()=runTest {
        val journal=MemoryJournal()
        val gate=CompletableDeferred<Unit>()
        val repo=FakeRepository().apply{write={_,_->assertEquals(1,journal.value.pending.size);gate.await();list(5,emptyList(),listOf(line(bought="60")))}}
        val coordinator=ShoppingPurchaseCoordinator(1,repo,backgroundScope,journal)
        coordinator.sync(list());coordinator.buy(line());coordinator.buy(line())
        runCurrent();assertEquals(1,repo.calls.size)
        gate.complete(Unit);runCurrent()
        assertTrue(coordinator.state.value.pending.isEmpty())
        assertEquals(1,coordinator.state.value.shopping!!.purchasedLines.size)
        assertTrue(journal.value.pending.isEmpty())
    }
    @Test fun lostResponseRetriesTheIdenticalOperationWithoutIncrementingQuantity()=runTest {
        val repo=FakeRepository().apply{write={_,_->if(calls.size==1)throw SocketTimeoutException()else list(5,emptyList(),listOf(line(bought="60")))}}
        val coordinator=ShoppingPurchaseCoordinator(1,repo,backgroundScope,MemoryJournal())
        coordinator.sync(list());coordinator.buy(line());runCurrent()
        assertEquals(ShoppingSyncPhase.UNKNOWN,coordinator.state.value.pending[7]!!.phase)
        coordinator.buy(line());coordinator.retryOriginal(7);runCurrent()
        assertEquals(2,repo.calls.size)
        assertEquals(repo.calls[0].second,repo.calls[1].second)
        assertEquals("60",repo.calls[1].second.quantity)
        assertTrue(coordinator.state.value.pending.isEmpty())
    }
    @Test fun restoredUncertainPurchaseQueriesReceiptThenReadsLatestState()=runTest {
        val item=ShoppingPendingPurchase(line(),ShoppingPurchaseRules.command(line(),"60","","persisted-key"),ShoppingSyncPhase.SUBMITTING)
        val journal=MemoryJournal(ShoppingJournalSnapshot(listOf(item)))
        val repo=FakeRepository().apply{receipt=list(5,emptyList(),listOf(line(bought="60")));current=list(9,listOf(line(8)),listOf(line(bought="30").copy(version=8)))}
        val coordinator=ShoppingPurchaseCoordinator(1,repo,backgroundScope,journal)
        coordinator.resume();runCurrent()
        assertEquals(listOf("persisted-key"),repo.queries)
        assertEquals(0,repo.calls.size)
        assertEquals(9L,coordinator.state.value.shopping!!.mealVersion)
        assertEquals("30",coordinator.state.value.shopping!!.purchasedLines.single().bought)
        assertTrue(journal.value.pending.isEmpty())
    }
    @Test fun receiptWithFailedLatestReadRemainsUncertainAndCanBeVerifiedAgain()=runTest {
        val repo=FakeRepository().apply{write={_,_->throw SocketTimeoutException()};failRead=true}
        val coordinator=ShoppingPurchaseCoordinator(1,repo,backgroundScope,MemoryJournal())
        coordinator.sync(list());coordinator.buy(line());runCurrent()
        val key=coordinator.state.value.pending[7]!!.command.operationKey
        coordinator.verify(7);runCurrent()
        assertEquals(ShoppingSyncPhase.UNKNOWN,coordinator.state.value.pending[7]!!.phase)
        assertEquals(key,coordinator.state.value.pending[7]!!.command.operationKey)
        repo.failRead=false;repo.current=list(5,emptyList(),listOf(line(bought="60")))
        coordinator.verify(7);runCurrent()
        assertTrue(coordinator.state.value.pending.isEmpty())
        assertEquals(1,repo.calls.size)
    }
    @Test fun versionConflictPreservesDraftAndRequiresNewExplicitSubmit()=runTest {
        val repo=FakeRepository().apply{current=list(9,listOf(line().copy(version=8)));write={_,_->if(calls.size==1)throw ApiException(409,"这项采购已变化")else list(10,emptyList(),listOf(line(bought="45")))}}
        val coordinator=ShoppingPurchaseCoordinator(1,repo,backgroundScope,MemoryJournal())
        coordinator.sync(list());coordinator.submit(line(),"45","0.02");runCurrent()
        assertEquals(ShoppingSyncPhase.FAILED,coordinator.state.value.pending[7]!!.phase)
        assertEquals(ShoppingDraft("45","0.02",4),coordinator.state.value.drafts[7])
        coordinator.retryOriginal(7);runCurrent();assertEquals(1,repo.calls.size)
        coordinator.submit(repo.current.lines.single(),"45","0.02");runCurrent()
        assertEquals(8L,repo.calls[1].second.expectedVersion)
        assertNotEquals(repo.calls[0].second.operationKey,repo.calls[1].second.operationKey)
    }
    @Test fun backgroundRefreshCannotSilentlyRebaseAnEditedQuantity()=runTest {
        val repo=FakeRepository()
        val coordinator=ShoppingPurchaseCoordinator(1,repo,backgroundScope,MemoryJournal())
        coordinator.sync(list())
        coordinator.edit(7,ShoppingDraft("45","0.02",4))
        val changed=line().copy(version=9,bought="20",reversibleQuantity="20")
        coordinator.sync(list(10,listOf(changed)))
        assertEquals(4L,coordinator.draft(changed,true).expectedVersion)
        coordinator.acknowledgeLatest(changed)
        val reviewed=coordinator.draft(changed,true)
        assertEquals(9L,reviewed.expectedVersion)
        assertEquals("45",reviewed.quantity)
        coordinator.submit(changed,reviewed.quantity,reviewed.price,reviewed.expectedVersion!!);runCurrent()
        assertEquals(9L,repo.calls.single().second.expectedVersion)
        assertEquals("45",repo.calls.single().second.quantity)
    }
    @Test fun lateOlderResponseCannotRestoreAlreadyBoughtRows()=runTest {
        val delayed=CompletableDeferred<ShoppingData>()
        val repo=FakeRepository().apply{write={id,_->if(id==7L)delayed.await()else list(6,emptyList(),listOf(line(7,"60"),line(8,"60")))}}
        val coordinator=ShoppingPurchaseCoordinator(1,repo,backgroundScope,MemoryJournal())
        coordinator.sync(list(pending=listOf(line(7),line(8))))
        coordinator.buy(line(7));coordinator.buy(line(8));runCurrent()
        assertEquals(6L,coordinator.state.value.shopping!!.mealVersion)
        delayed.complete(list(5,listOf(line(8)),listOf(line(7,"60"))));runCurrent()
        assertEquals(6L,coordinator.state.value.shopping!!.mealVersion)
        assertTrue(coordinator.state.value.shopping!!.lines.isEmpty())
        assertTrue(coordinator.state.value.pending.isEmpty())
    }
    @Test fun successfulWriteWithFailedFreshReadRetainsKeyUntilCurrentInventoryIsKnown()=runTest {
        val repo=FakeRepository().apply{failRead=true;write={_,_->list(5,emptyList(),listOf(line(bought="60")))}}
        val coordinator=ShoppingPurchaseCoordinator(1,repo,backgroundScope,MemoryJournal())
        coordinator.sync(list());coordinator.buy(line());runCurrent()
        val pending=coordinator.state.value.pending[7]!!
        assertEquals(ShoppingSyncPhase.UNKNOWN,pending.phase)
        assertTrue(pending.message.contains("已保存"))
        assertEquals(4L,coordinator.state.value.shopping!!.mealVersion)
        repo.failRead=false;repo.current=list(8,listOf(line(8)),listOf(line(bought="60").copy(consumedQuantity="60",canUndo=false,reversibleQuantity="0")))
        coordinator.verify(7);runCurrent()
        assertEquals(1,repo.calls.size)
        assertEquals(pending.command.operationKey,repo.queries.single())
        assertEquals(8L,coordinator.state.value.shopping!!.mealVersion)
        assertFalse(coordinator.state.value.shopping!!.purchasedLines.single().canUndo)
    }
    @Test fun journalFailurePreventsAnyPurchaseRequest()=runTest {
        val repo=FakeRepository()
        val journal=MemoryJournal().apply{failWrite=true}
        val coordinator=ShoppingPurchaseCoordinator(1,repo,backgroundScope,journal)
        coordinator.sync(list());coordinator.buy(line());runCurrent()
        assertEquals(0,repo.calls.size)
        assertEquals(ShoppingSyncPhase.FAILED,coordinator.state.value.pending[7]!!.phase)
    }
    @Test fun journalFailureDuringReplayCannotReleaseAnAlreadyUncertainOperation()=runTest {
        val journal=MemoryJournal()
        val repo=FakeRepository().apply{write={_,_->throw SocketTimeoutException()}}
        val coordinator=ShoppingPurchaseCoordinator(1,repo,backgroundScope,journal)
        coordinator.sync(list());coordinator.buy(line());runCurrent()
        val original=coordinator.state.value.pending[7]!!.command
        journal.failWrite=true
        coordinator.retryOriginal(7);runCurrent()
        assertEquals(ShoppingSyncPhase.UNKNOWN,coordinator.state.value.pending[7]!!.phase)
        assertEquals(original,coordinator.state.value.pending[7]!!.command)
        coordinator.buy(line());runCurrent()
        assertEquals(1,repo.calls.size)
    }
    @Test fun unreadableJournalBlocksPurchasingInsteadOfLosingUncertainOperations()=runTest {
        val repo=FakeRepository()
        val journal=object:ShoppingPurchaseJournal{override fun read():ShoppingJournalSnapshot=error("invalid");override suspend fun write(value:ShoppingJournalSnapshot){}}
        val coordinator=ShoppingPurchaseCoordinator(1,repo,backgroundScope,journal)
        coordinator.sync(list());coordinator.buy(line());runCurrent()
        assertTrue(coordinator.state.value.storageBlocked)
        assertTrue(coordinator.state.value.unresolved)
        assertEquals(0,repo.calls.size)
    }
    @Test fun householdStockRetriesTheSameGapAcrossReopeningWithoutCreatingAPurchase() = runTest {
        val partial = line().copy(requiredQuantity = "100", coveredByStockQuantity = "40")
        val original = list(pending = listOf(partial))
        val covered = InStockLine(7, "番茄", "蔬菜", "克", "100", "100")
        val ready = list(5, emptyList()).copy(inStockLines = listOf(covered))
        val keys = mutableListOf<String>()
        var current = original
        val repo = object : FoodRepository() {
            override suspend fun shopping(id: Long) = current
            override suspend fun useHouseholdStock(line: ShoppingLine, operationKey: String) {
                assertEquals("60", line.quantity)
                assertEquals(4L, line.version)
                keys += operationKey
                if (keys.size == 1) throw SocketTimeoutException()
                current = ready
            }
        }
        val first = ShoppingPurchaseCoordinator(10, repo, backgroundScope, MemoryJournal())
        first.sync(original)
        assertTrue(first.useHouseholdStock(partial))
        assertFalse(first.useHouseholdStock(partial))
        runCurrent()
        val reopened = ShoppingPurchaseCoordinator(10, repo, backgroundScope, MemoryJournal())
        reopened.sync(original)
        assertTrue(reopened.useHouseholdStock(partial))
        runCurrent()
        assertEquals(listOf(keys.first(), keys.first()), keys)
        assertEquals(ready, reopened.state.value.shopping)
        assertTrue(reopened.state.value.shopping!!.purchasedLines.isEmpty())
    }
    private class MemoryJournal(var value:ShoppingJournalSnapshot=ShoppingJournalSnapshot()):ShoppingPurchaseJournal {
        var failWrite=false
        override fun read()=value
        override suspend fun write(value:ShoppingJournalSnapshot){if(failWrite)error("storage unavailable");this.value=value}
    }
    private inner class FakeRepository:FoodRepository() {
        val calls=mutableListOf<Pair<Long,ShoppingPurchaseCommand>>()
        val queries=mutableListOf<String>()
        var current=list()
        var receipt=list()
        var failRead=false
        var write:suspend (Long,ShoppingPurchaseCommand)->ShoppingData={_,_->current}
        override suspend fun shopping(id:Long):ShoppingData{if(failRead)throw SocketTimeoutException();return current}
        override suspend fun setPurchased(mealId:Long,lineId:Long,command:ShoppingPurchaseCommand):ShoppingData{calls+=lineId to command;val result=write(lineId,command);if(result.mealVersion>=current.mealVersion)current=result;return result}
        override suspend fun purchaseOperation(mealId:Long,operationKey:String):ShoppingData{queries+=operationKey;return receipt}
    }
}
