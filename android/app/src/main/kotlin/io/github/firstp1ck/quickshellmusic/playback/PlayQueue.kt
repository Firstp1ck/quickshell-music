package io.github.firstp1ck.quickshellmusic.playback

import kotlin.random.Random

/**
 * The queue in both orders. Every edit returns a new queue whose shuffle order is complete.
 *
 * Edits keep both orders up to date even while shuffle is off, because the database stores both.
 */
internal class PlayQueue(val rows: List<QueueRow> = emptyList()) {
    private val shuffled by lazy { rows.sortedBy { it.shufflePosition } }

    /** Positions in [rows], in shuffle order. */
    fun shuffleOrder(): IntArray {
        val positions = rows.withIndex().associate { (index, row) -> row.id to index }
        return IntArray(rows.size) { positions.getValue(shuffled[it].id) }
    }

    fun order(shuffle: Boolean): List<QueueRow> = if (shuffle) shuffled else rows

    operator fun get(id: Long): QueueRow? = rows.find { it.id == id }

    fun indexOf(id: Long): Int = rows.indexOfFirst { it.id == id }

    fun next(id: Long, shuffle: Boolean, wrap: Boolean): QueueRow? = neighbour(id, shuffle, wrap, 1)

    fun previous(id: Long, shuffle: Boolean, wrap: Boolean): QueueRow? = neighbour(id, shuffle, wrap, -1)

    private fun neighbour(id: Long, shuffle: Boolean, wrap: Boolean, step: Int): QueueRow? {
        val order = order(shuffle)
        val index = order.indexOfFirst { it.id == id } + step
        return if (wrap) order[index.mod(order.size)] else order.getOrNull(index)
    }

    /**
     * Adds a song that plays last in both orders, so it never overtakes a "Play next" request.
     *
     * @param beforeLast whether the last row of the shuffle order plays now and the rows before it are
     *   the next pass, see [nextPass]. The song then plays last in that pass.
     */
    fun append(id: Long, path: String, beforeLast: Boolean): PlayQueue {
        val row = QueueRow(id, path, 0)
        val end = shuffled.size - if (beforeLast) 1 else 0
        return of(rows + row, shuffled.take(end) + row + shuffled.drop(end))
    }

    /** Adds a song directly after [current] in both orders, or first when nothing is current. */
    fun insertAfter(current: Long?, id: Long, path: String): PlayQueue =
        QueueRow(id, path, 0).let { of(rows.plusAfter(current, it), shuffled.plusAfter(current, it)) }

    /**
     * Moves another row directly after [current].
     *
     * @param shuffledAfter the row it follows in the shuffle order. Null puts it first, see [nextPass].
     */
    fun moveAfter(current: Long, id: Long, shuffledAfter: Long?): PlayQueue {
        val row = getValue(id)
        return of((rows - row).plusAfter(current, row), (shuffled - row).plusAfter(shuffledAfter, row))
    }

    /** Makes [id] play next with shuffle, so a jump to it skips no waiting song. See [moveAfter]. */
    fun bringForward(id: Long, shuffledAfter: Long?): PlayQueue {
        val row = getValue(id)
        return of(rows, (shuffled - row).plusAfter(shuffledAfter, row))
    }

    /** Makes [id] the shuffle predecessor of [current], so that [current] plays again after it. */
    fun bringBefore(current: Long, id: Long): PlayQueue {
        val row = getValue(id)
        val others = shuffled - row
        val index = others.indexOfFirst { it.id == current }
        return of(rows, others.take(index) + row + others.drop(index))
    }

    fun remove(id: Long): PlayQueue = getValue(id).let { of(rows - it, shuffled - it) }

    /** A new random order that starts with [first]. */
    fun reshuffled(first: Long, random: Random): PlayQueue {
        val row = getValue(first)
        return of(rows, listOf(row) + (rows - row).shuffled(random))
    }

    /**
     * A new random order that ends with [last], the song that plays now.
     *
     * Repeating continues at the front, so the next pass is known while [last] still plays and does
     * not start with it. [beginPass] then gives [last] its place in that pass.
     */
    fun nextPass(last: Long, random: Random): PlayQueue {
        val row = getValue(last)
        return of(rows, (rows - row).shuffled(random) + row)
    }

    /** Moves the last row of the shuffle order to a random place after the first. */
    fun beginPass(random: Random): PlayQueue {
        val others = shuffled.dropLast(1)
        val place = random.nextInt(1, shuffled.size)
        return of(rows, others.take(place) + shuffled.last() + others.drop(place))
    }

    private fun getValue(id: Long): QueueRow = requireNotNull(get(id)) { "The row is not queued" }

    private fun List<QueueRow>.plusAfter(current: Long?, row: QueueRow): List<QueueRow> {
        val index = indexOfFirst { it.id == current } + 1
        return subList(0, index) + row + subList(index, size)
    }

    private fun of(rows: List<QueueRow>, shuffled: List<QueueRow>): PlayQueue {
        val ranks = shuffled.withIndex().associate { (rank, row) -> row.id to rank }
        return PlayQueue(rows.map { it.copy(shufflePosition = ranks.getValue(it.id)) })
    }
}
