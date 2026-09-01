package com.example.account_book.ui.auth

internal enum class RetryAfterResult { Accepted, Invalid }

internal class PasswordRecoveryPolicy(
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var clientDeadlineNanos: Long? = null
    private var serverDeadlineNanos: Long? = null

    fun accepted() {
        clientDeadlineNanos = checkedDeadline(CLIENT_WAIT_SECONDS) ?: nanoTime()
    }

    fun rateLimited(header: String?): RetryAfterResult {
        if (header == null || !POSITIVE_ASCII_SECONDS.matches(header)) return RetryAfterResult.Invalid
        val seconds = header.toLongOrNull()?.takeIf { it > 0 } ?: return RetryAfterResult.Invalid
        val deadline = checkedDeadline(seconds) ?: return RetryAfterResult.Invalid
        val current = serverDeadlineNanos
        if (current == null || deadline > current) serverDeadlineNanos = deadline
        return RetryAfterResult.Accepted
    }

    fun canSend(): Boolean = remainingSeconds() == 0L

    fun serverWaitActive(): Boolean = serverDeadlineNanos?.let { deadline ->
        try {
            Math.subtractExact(deadline, nanoTime()) > 0
        } catch (_: ArithmeticException) {
            false
        }
    } ?: false

    fun remainingSeconds(): Long {
        val deadline = listOfNotNull(clientDeadlineNanos, serverDeadlineNanos).maxOrNull() ?: return 0
        val remaining = try {
            Math.subtractExact(deadline, nanoTime())
        } catch (_: ArithmeticException) {
            return 0
        }
        if (remaining <= 0) return 0
        return (remaining / NANOS_PER_SECOND) + if (remaining % NANOS_PER_SECOND == 0L) 0 else 1
    }

    private fun checkedDeadline(seconds: Long): Long? = try {
        Math.addExact(nanoTime(), Math.multiplyExact(seconds, NANOS_PER_SECOND))
    } catch (_: ArithmeticException) {
        null
    }

    companion object {
        private const val CLIENT_WAIT_SECONDS = 60L
        private const val NANOS_PER_SECOND = 1_000_000_000L
        private val POSITIVE_ASCII_SECONDS = Regex("[1-9][0-9]*")

        fun waitMessage(seconds: Long): String =
            "请求次数较多，请在 ${seconds / 60} 分 ${seconds % 60} 秒后重试。"
    }
}
