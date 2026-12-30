package com.mikevols.star

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Gets a voice clip without ever waiting long on one that's stuck. No Android here, so test/run.sh can check it. */
object Race {
    /**
     * Asks [first]. If it fails, or isn't back within [headStart] ms, asks [backup] too, and takes whichever is ready
     * first. Null when both fail or [cap] ms have gone by.
     */
    fun <T : Any> run(cap: Long, headStart: Long, first: () -> T?, backup: (() -> T?)?): T? {
        val done = LinkedBlockingQueue<Array<Any?>>()
        fun go(f: () -> T?) = thread(isDaemon = true) { done.put(arrayOf(try { f() } catch (e: Exception) { null })) }
        val end = System.nanoTime() + cap * 1_000_000
        fun left() = (end - System.nanoTime()) / 1_000_000
        go(first)
        var running = 1; var spare = backup
        while (running > 0) {
            val wait = if (spare != null) minOf(headStart, left()) else left()
            val r = done.poll(maxOf(0L, wait), TimeUnit.MILLISECONDS)
            if (r != null) {
                running--
                @Suppress("UNCHECKED_CAST") (r[0] as T?)?.let { return it }
            } else if (left() <= 0) return null
            spare?.let { go(it); running++ }
            spare = null
        }
        return null
    }
}
