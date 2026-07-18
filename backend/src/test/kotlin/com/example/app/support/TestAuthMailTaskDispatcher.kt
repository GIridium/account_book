package com.example.app.support

import com.example.app.service.AuthMailTask
import com.example.app.service.AuthMailTaskDispatcher
import com.example.app.service.AuthMailTaskProcessor
import com.example.app.service.authAsyncUnavailable
import java.util.ArrayDeque

class TestAuthMailTaskDispatcher(
    private val processor: AuthMailTaskProcessor,
) : AuthMailTaskDispatcher {
    private val tasks = ArrayDeque<AuthMailTask>()
    @Volatile
    private var rejecting = false

    override fun enqueue(task: AuthMailTask) {
        if (rejecting) throw authAsyncUnavailable()
        synchronized(tasks) { tasks.addLast(task) }
    }

    fun runNext(): Boolean {
        val task = synchronized(tasks) { tasks.pollFirst() } ?: return false
        processor.process(task)
        return true
    }

    fun runAll() {
        while (runNext()) {
            // Drain deterministically without timing assumptions.
        }
    }

    fun reject(value: Boolean = true) {
        rejecting = value
    }

    fun queuedCount(): Int = synchronized(tasks) { tasks.size }

    fun reset() {
        synchronized(tasks) { tasks.clear() }
        rejecting = false
    }
}
