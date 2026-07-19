package com.example.app.service

import com.example.app.exception.AuthException
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import java.util.concurrent.RejectedExecutionException

enum class AuthMailTaskType {
    VERIFICATION_RESEND,
    PASSWORD_RESET,
}

data class AuthMailTask(
    val type: AuthMailTaskType,
    val emailNormalized: String,
)

interface AuthMailTaskDispatcher {
    fun enqueue(task: AuthMailTask)
}

@Service
class ExecutorAuthMailTaskDispatcher(
    @Qualifier("authMailTaskExecutor")
    private val executor: TaskExecutor,
    private val processor: AuthMailTaskProcessor,
) : AuthMailTaskDispatcher {
    override fun enqueue(task: AuthMailTask) {
        try {
            executor.execute { processor.process(task) }
        } catch (_: RejectedExecutionException) {
            throw authAsyncUnavailable()
        }
    }
}

fun authAsyncUnavailable() = AuthException(
    HttpStatus.SERVICE_UNAVAILABLE,
    "AUTH_ASYNC_UNAVAILABLE",
    "Unable to accept the request at this time. Please try again later.",
)
