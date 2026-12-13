package com.obddash

/** Phone and projected plots share one pixel/time scale, independent of card width and density. */
internal class PlotWindow(private val times: LongArray, count: Int, private val now: Long,
                          private val right: Float, left: Float) {
    private val offset = times.size - count
    val first = (times.binarySearch(now - ((right - left) * 1000 / PIXELS_PER_SECOND).toLong())
        .let { if (it >= 0) it else -it - 1 } - offset).coerceIn(0, count)
    fun x(i: Int) = right - (now - times[offset + i]) * (PIXELS_PER_SECOND / 1000)
    fun gapBefore(i: Int) = i > first && times[offset + i] - times[offset + i - 1] > 1000

    companion object { const val PIXELS_PER_SECOND = 4f }
}
