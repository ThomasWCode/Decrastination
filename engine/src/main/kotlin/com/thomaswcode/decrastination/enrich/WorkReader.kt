package com.thomaswcode.decrastination.enrich

import com.anthropic.client.AnthropicClient
import com.anthropic.core.JsonValue
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A job of the queue's asked of Claude here (D-177), the server's way when the PC's worker isn't there to run it: its
 * instructions, what goes with them, its question and the shape of its answer, as the job holds them, so the words are the ones
 * the worker would have been given. Its answer's text is read by whoever queued the job.
 */
class WorkReader(private val client: AnthropicClient, val model: String = ClaudeEnricher.MODEL) {
    data class Result(val text: String?, val costUsd: Double, val refused: Boolean = false, val usage: ModelCalls.Usage = ModelCalls.Usage.NONE)

    suspend fun ask(job: ModelEffort.Job, system: String, second: String, prompt: String, schema: Map<String, Any>): Result {
        val format = JsonOutputFormat.Schema.builder().apply { schema.forEach { (k, v) -> putAdditionalProperty(k, JsonValue.from(v)) } }.build()
        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(ClaudeEnricher.MAX_TOKENS)
            .systemOfTextBlockParams(ModelCalls.systemBlocks(system, second))
            .addUserMessage(prompt.take(Pricing.MAX_INPUT_CHARS))
            .outputConfig(OutputConfig.builder().effort(ModelEffort.of(job)).format(JsonOutputFormat.builder().schema(format).build()).build())
            .putAdditionalHeader("anthropic-beta", ClaudeEnricher.FALLBACK_BETA)
            .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
            .build()
        val message = withContext(Dispatchers.IO) { client.messages().create(params) }
        val cost = Pricing.costUsd(message)
        val usage = ModelCalls.usage(message)
        when (message.stopReason().orElse(null)) {
            StopReason.REFUSAL -> return Result(null, cost, refused = true, usage = usage)
            StopReason.MAX_TOKENS -> return Result(null, cost, usage = usage)
            else -> Unit
        }
        return Result(message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("").takeIf { it.isNotBlank() }, cost, usage = usage)
    }
}
