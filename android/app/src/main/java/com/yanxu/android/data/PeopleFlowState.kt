package com.yanxu.android.data

/** Opaque snapshot content keeps fields added by older/newer clients intact. */
data class PeopleDraftPerson(val key: String, val profileId: Long?, val snapshot: String)

data class PeopleCountPlan(val current: Int, val target: Int) {
    init { require(target > 0) { "用餐人数须为正整数" } }
    val addCount get() = (target - current).coerceAtLeast(0)
    val removeCount get() = (current - target).coerceAtLeast(0)
}

/** The single ordered participant state used by creation and every meal editing entry. */
data class OrderedPeopleDraft(
    val people: List<PeopleDraftPerson> = emptyList(),
    val removed: List<PeopleDraftPerson> = emptyList(),
) {
    init {
        require(people.all { it.key.isNotBlank() } && people.map { it.key }.distinct().size == people.size) { "人员标识缺失或重复，请恢复最新快照" }
        require(people.mapNotNull { it.profileId }.let { it.distinct().size == it.size }) { "同一档案不能重复加入" }
    }
    fun add(person: PeopleDraftPerson): OrderedPeopleDraft {
        require(people.none { it.key == person.key || (person.profileId != null && it.profileId == person.profileId) }) { "人员已在本餐中" }
        val restored = removed.firstOrNull { it.key == person.key || (person.profileId != null && it.profileId == person.profileId) } ?: person
        return copy(people = people + restored, removed = removed.filterNot { it.key == restored.key })
    }
    fun update(key: String, snapshot: String): OrderedPeopleDraft {
        require(people.any { it.key == key }) { "人员已不在本餐中" }
        return copy(people = people.map { if (it.key == key) it.copy(snapshot = snapshot) else it })
    }
    fun remove(keys: Set<String>): OrderedPeopleDraft {
        require(keys.isNotEmpty() && people.count { it.key in keys } == keys.size) { "请选择要移除的具体人员" }
        val removedNow = people.filter { it.key in keys }
        return copy(people = people.filterNot { it.key in keys }, removed = (removed.filterNot { old -> removedNow.any { it.key == old.key } } + removedNow))
    }
    fun applyReduction(target: Int, selectedKeys: Set<String>): OrderedPeopleDraft {
        val plan = PeopleCountPlan(people.size, target)
        require(plan.removeCount > 0 && selectedKeys.size == plan.removeCount) { "请选择恰好 ${plan.removeCount} 位要移除的人员" }
        return remove(selectedKeys)
    }
    fun move(key: String, offset: Int): OrderedPeopleDraft {
        val from = people.indexOfFirst { it.key == key }
        require(from >= 0) { "人员已不在本餐中" }
        val to = (from + offset).coerceIn(0, people.lastIndex)
        val next = people.toMutableList(); next.add(to, next.removeAt(from))
        return copy(people = next)
    }
}

/** Only this occasion suggests a headcount; a suggestion never changes the actual roster. */
fun occasionPeopleSuggestion(occasion: String): Int? = if (occasion == "双人晚餐") 2 else null

/** Opening an existing meal must not invent a dish-count mutation alongside a visual edit. */
fun resolvePeopleDishCount(edit: Boolean, edited: Boolean, text: String): Int? {
    if (edit && !edited && text.isBlank()) return null
    return text.toIntOrNull()?.takeIf { it in 1..12 } ?: throw IllegalArgumentException("菜品数量须为 1–12 道")
}
