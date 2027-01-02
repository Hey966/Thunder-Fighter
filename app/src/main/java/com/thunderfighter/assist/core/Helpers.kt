package com.thunderfighter.assist.core

import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.FutureTask

/** Threads that share the work on a picture with the one that received it. */
object Helpers {
    /** Called on every new helper, for example to raise its priority. */
    @Volatile var onStart: () -> Unit = {}

    private val pool = Executors.newFixedThreadPool(2) { work ->
        Thread({
            onStart()
            work.run()
        }, "look").apply { isDaemon = true }
    }

    fun <T> run(work: () -> T): Task<T> = Task(FutureTask(work)).also { pool.execute(it.future) }

    class Task<T>(internal val future: FutureTask<T>) {
        /** Waits for the end, whether or not it went well. */
        fun join() {
            // A task nobody has begun yet is done right here instead.
            future.run()
            try {
                (future as Future<T>).get()
            } catch (_: ExecutionException) {
            }
        }

        fun get(): T = future.get()
    }
}
