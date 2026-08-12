package com.example.account_book.network.model.v5

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import okhttp3.ResponseBody
import okio.Buffer
import java.io.StringReader

internal enum class ApiErrorKind {
    BAD_REQUEST,
    UNAUTHORIZED,
    FORBIDDEN,
    NOT_FOUND,
    CONFLICT,
    RATE_LIMITED,
    SERVER_ERROR,
}

internal data class FieldErrorDto(
    val field: String,
    val message: String,
)

internal data class ControlledApiError(
    val kind: ApiErrorKind,
    val code: String,
    val message: String,
    val fieldErrors: List<FieldErrorDto>,
    val retryAfterSeconds: Long?,
)

internal sealed interface ApiErrorParseResult {
    data class Parsed(val error: ControlledApiError) : ApiErrorParseResult
    data object Rejected : ApiErrorParseResult
    data object NoContent : ApiErrorParseResult
}

internal object ApiErrorParser {
    const val MAX_ERROR_BODY_BYTES = 16 * 1024

    fun parse(
        httpStatus: Int,
        body: ResponseBody,
        retryAfter: String? = null,
    ): ApiErrorParseResult {
        if (httpStatus == 204) {
            body.close()
            return ApiErrorParseResult.NoContent
        }
        val kind = classify(httpStatus) ?: run {
            body.close()
            return ApiErrorParseResult.Rejected
        }
        val json = readBounded(body) ?: return ApiErrorParseResult.Rejected
        val payload = parsePayload(json) ?: return ApiErrorParseResult.Rejected
        if (payload.status != httpStatus) return ApiErrorParseResult.Rejected

        val serverFailure = kind == ApiErrorKind.SERVER_ERROR
        return ApiErrorParseResult.Parsed(
            ControlledApiError(
                kind = kind,
                code = if (serverFailure) SERVER_ERROR else payload.code,
                message = if (serverFailure) SERVER_ERROR else payload.message,
                fieldErrors = if (serverFailure) emptyList() else payload.fieldErrors,
                retryAfterSeconds = if (kind == ApiErrorKind.RATE_LIMITED) parseRetryAfter(retryAfter) else null,
            ),
        )
    }

    private fun classify(status: Int): ApiErrorKind? = when (status) {
        400 -> ApiErrorKind.BAD_REQUEST
        401 -> ApiErrorKind.UNAUTHORIZED
        403 -> ApiErrorKind.FORBIDDEN
        404 -> ApiErrorKind.NOT_FOUND
        409 -> ApiErrorKind.CONFLICT
        429 -> ApiErrorKind.RATE_LIMITED
        in 500..599 -> ApiErrorKind.SERVER_ERROR
        else -> null
    }

    private fun readBounded(body: ResponseBody): String? = body.use { responseBody ->
        val declaredLength = responseBody.contentLength()
        if (declaredLength > MAX_ERROR_BODY_BYTES) return@use null

        val buffer = Buffer()
        val source = responseBody.source()
        while (buffer.size <= MAX_ERROR_BODY_BYTES) {
            val remaining = MAX_ERROR_BODY_BYTES + 1L - buffer.size
            val read = source.read(buffer, minOf(remaining, READ_CHUNK_BYTES))
            if (read == -1L) break
        }
        if (buffer.size > MAX_ERROR_BODY_BYTES) null else buffer.readString(Charsets.UTF_8)
    }

    private fun parsePayload(json: String): ParsedPayload? = try {
        JsonReader(StringReader(json)).use { reader ->
            reader.isLenient = false
            val names = mutableSetOf<String>()
            var timestamp: String? = null
            var status: Int? = null
            var code: String? = null
            var error: String? = null
            var message: String? = null
            var fieldErrors: List<FieldErrorDto>? = null

            requireToken(reader, JsonToken.BEGIN_OBJECT)
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                if (!names.add(name)) rejectSchema()
                when (name) {
                    "timestamp" -> timestamp = readString(reader, MAX_TEXT_LENGTH)
                    "status" -> status = readInt(reader)
                    "code" -> code = readString(reader, MAX_TEXT_LENGTH)
                    "error" -> error = readString(reader, MAX_TEXT_LENGTH)
                    "message" -> message = readString(reader, MAX_MESSAGE_LENGTH)
                    "fieldErrors" -> fieldErrors = readFieldErrors(reader)
                    else -> rejectSchema()
                }
            }
            reader.endObject()
            requireToken(reader, JsonToken.END_DOCUMENT)
            if (timestamp == null || status == null || code == null || error == null || message == null || fieldErrors == null) {
                rejectSchema()
            }
            ParsedPayload(
                status = status,
                code = code,
                message = message,
                fieldErrors = fieldErrors,
            )
        }
    } catch (_: Exception) {
        null
    }

    private fun readFieldErrors(reader: JsonReader): List<FieldErrorDto> {
        requireToken(reader, JsonToken.BEGIN_ARRAY)
        val results = mutableListOf<FieldErrorDto>()
        val fields = mutableSetOf<String>()
        reader.beginArray()
        while (reader.hasNext()) {
            if (results.size >= MAX_FIELD_ERRORS) rejectSchema()
            requireToken(reader, JsonToken.BEGIN_OBJECT)
            reader.beginObject()
            val names = mutableSetOf<String>()
            var field: String? = null
            var message: String? = null
            while (reader.hasNext()) {
                val name = reader.nextName()
                if (!names.add(name)) rejectSchema()
                when (name) {
                    "field" -> field = readString(reader, MAX_TEXT_LENGTH)
                    "message" -> message = readString(reader, MAX_MESSAGE_LENGTH)
                    else -> rejectSchema()
                }
            }
            reader.endObject()
            val exactField = field ?: rejectSchema()
            val exactMessage = message ?: rejectSchema()
            if (!fields.add(exactField)) rejectSchema()
            results += FieldErrorDto(exactField, exactMessage)
        }
        reader.endArray()
        return results
    }

    private fun readString(reader: JsonReader, maximumLength: Int): String {
        requireToken(reader, JsonToken.STRING)
        val value = reader.nextString()
        if (value.isEmpty() || value.length > maximumLength || value.any { it.isISOControl() }) rejectSchema()
        return value
    }

    private fun readInt(reader: JsonReader): Int {
        requireToken(reader, JsonToken.NUMBER)
        return try {
            reader.nextInt()
        } catch (_: NumberFormatException) {
            rejectSchema()
        }
    }

    private fun requireToken(reader: JsonReader, expected: JsonToken) {
        if (reader.peek() != expected) rejectSchema()
    }

    private fun parseRetryAfter(value: String?): Long? {
        if (value == null || !RETRY_AFTER_PATTERN.matches(value)) return null
        return value.toLongOrNull()
    }

    private fun rejectSchema(): Nothing = throw RejectedSchemaException()

    private data class ParsedPayload(
        val status: Int,
        val code: String,
        val message: String,
        val fieldErrors: List<FieldErrorDto>,
    )

    private class RejectedSchemaException : RuntimeException()

    private const val SERVER_ERROR = "SERVER_ERROR"
    private const val MAX_TEXT_LENGTH = 256
    private const val MAX_MESSAGE_LENGTH = 1_024
    private const val MAX_FIELD_ERRORS = 32
    private const val READ_CHUNK_BYTES = 8_192L
    private val RETRY_AFTER_PATTERN = Regex("[0-9]{1,19}")
}
