package com.dragoncitybot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader

enum class BotMode { SEQUENCE, POLL_LOOP }

/** One step in a linear, per-cycle sequence (terra_breed-style nested ifs). */
data class BotStep(
    val name: String,
    val template: String?,       // null when this is a pure coordinate tap
    val confidence: Double,
    val click: Boolean,
    val delayAfterMs: Long,
    val requiredToAdvance: Boolean,
    val repeat: Int,             // >1 = best-effort repeated clicks (e.g. collecting food icons)
    val tapXFrac: Double?,       // fractional coords for fixed-position taps (arena dragon picker etc.)
    val tapYFrac: Double?
)

/** One entry in a poll_loop bot's priority-ordered watch list (dragon_rescue-style while-True). */
data class Watcher(
    val name: String,
    val template: String,
    val confidence: Double,
    val click: Boolean,
    val stop: Boolean,
    val delayAfterMs: Long
)

data class BotConfig(
    val botName: String,
    val displayName: String,
    val instructions: String,
    val maxCycles: Int,
    val defaultCycles: Int,
    val cycles: Int,
    val mode: BotMode,
    val steps: List<BotStep>,        // SEQUENCE mode
    val watchers: List<Watcher>,     // POLL_LOOP mode
    val pollDelayMs: Long,
    val counterWatcher: String?      // POLL_LOOP: watcher name whose click increments the cycle counter
)

data class BotMeta(
    val botName: String,
    val displayName: String,
    val instructions: String,
    val maxCycles: Int,
    val defaultCycles: Int
)

object BotSequenceLoader {

    fun listBots(context: Context): List<BotMeta> {
        val files = context.assets.list("bots")?.filter { it.endsWith(".json") } ?: emptyList()
        return files.map { fileName ->
            val botName = fileName.removeSuffix(".json")
            val obj = JSONObject(readAsset(context, "bots/$fileName"))
            BotMeta(
                botName = botName,
                displayName = obj.optString("display_name", botName),
                instructions = obj.optString("instructions", ""),
                maxCycles = obj.optInt("max_cycles", 40),
                defaultCycles = obj.optInt("default_cycles", 1)
            )
        }
    }

    fun load(context: Context, botName: String, cycles: Int): BotConfig {
        val obj = JSONObject(readAsset(context, "bots/$botName.json"))
        val mode = if (obj.optString("mode", "sequence") == "poll_loop") BotMode.POLL_LOOP else BotMode.SEQUENCE

        val steps = mutableListOf<BotStep>()
        if (obj.has("steps")) {
            val arr: JSONArray = obj.getJSONArray("steps")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                steps.add(
                    BotStep(
                        name = o.getString("name"),
                        template = if (o.has("template")) o.getString("template") else null,
                        confidence = o.optDouble("confidence", 0.8),
                        click = o.optBoolean("click", true),
                        delayAfterMs = o.optLong("delay_after_ms", 500),
                        requiredToAdvance = o.optBoolean("required_to_advance", true),
                        repeat = o.optInt("repeat", 1),
                        tapXFrac = if (o.has("tap_x_frac")) o.getDouble("tap_x_frac") else null,
                        tapYFrac = if (o.has("tap_y_frac")) o.getDouble("tap_y_frac") else null
                    )
                )
            }
        }

        val watchers = mutableListOf<Watcher>()
        if (obj.has("watchers")) {
            val arr: JSONArray = obj.getJSONArray("watchers")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                watchers.add(
                    Watcher(
                        name = o.getString("name"),
                        template = o.getString("template"),
                        confidence = o.optDouble("confidence", 0.8),
                        click = o.optBoolean("click", true),
                        stop = o.optBoolean("stop", false),
                        delayAfterMs = o.optLong("delay_after_ms", 0)
                    )
                )
            }
        }

        return BotConfig(
            botName = botName,
            displayName = obj.optString("display_name", botName),
            instructions = obj.optString("instructions", ""),
            maxCycles = obj.optInt("max_cycles", 40),
            defaultCycles = obj.optInt("default_cycles", 1),
            cycles = cycles,
            mode = mode,
            steps = steps,
            watchers = watchers,
            pollDelayMs = obj.optLong("poll_delay_ms", 500),
            counterWatcher = if (obj.has("counter_watcher")) obj.getString("counter_watcher") else null
        )
    }

    private fun readAsset(context: Context, path: String): String =
        context.assets.open(path).bufferedReader().use(BufferedReader::readText)
}