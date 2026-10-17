package app.msgr.core.messaging

import java.util.PriorityQueue

/** The in-memory store's bounded page selection: sorting a whole history would defeat the backup's page budget. */
internal fun <T> backupPage(source: Sequence<T>, limit: Int, order: Comparator<T>): List<T> {
    require(limit > 0)
    val selected = PriorityQueue<T>(limit, order.reversed())
    source.forEach { row ->
        if (selected.size < limit) {
            selected.add(row)
        } else if (order.compare(row, selected.peek()) < 0) {
            selected.poll()
            selected.add(row)
        }
    }
    return selected.sortedWith(order)
}
