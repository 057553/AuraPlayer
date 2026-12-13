package btm.m.auraplayer.playback

import org.json.JSONObject

internal enum class DayPart(val hours: String, val defaultStyle: WeatherStyle) {
    DAWN("05:00–08:00", WeatherStyle.MIST),
    DAY("08:00–17:00", WeatherStyle.SUN),
    DUSK("17:00–20:00", WeatherStyle.CLOUD),
    NIGHT("20:00–05:00", WeatherStyle.STARS);

    companion object {
        fun at(hour: Int) = when (hour) {
            in 5..7 -> DAWN
            in 8..16 -> DAY
            in 17..19 -> DUSK
            else -> NIGHT
        }
    }
}

internal enum class Sky(val style: WeatherStyle) {
    CLEAR(WeatherStyle.SUN), CLOUD(WeatherStyle.CLOUD), FOG(WeatherStyle.MIST),
    DRIZZLE(WeatherStyle.DRIZZLE), RAIN(WeatherStyle.RAIN), SLEET(WeatherStyle.SLEET),
    SNOW(WeatherStyle.SNOW), STORM(WeatherStyle.STORM);

    companion object {
        fun fromCode(code: Int): Sky? = when (code) {
            0, 1 -> CLEAR
            2, 3 -> CLOUD
            45, 48 -> FOG
            51, 53, 55 -> DRIZZLE
            56, 57, 66, 67 -> SLEET
            61, 63, 65, 80, 81, 82 -> RAIN
            71, 73, 75, 77, 85, 86 -> SNOW
            95, 96, 99 -> STORM
            else -> null
        }
    }
}

internal fun DayPart.ruleKey(sky: Sky?) = name + (sky?.let { "." + it.name } ?: "")

internal fun DayPart.defaultFor(sky: Sky?): WeatherStyle = when (sky) {
    null -> defaultStyle
    Sky.CLEAR -> if (this == DayPart.NIGHT) WeatherStyle.STARS else WeatherStyle.SUN
    else -> sky.style
}

internal fun WeatherSettings.effect(part: DayPart, sky: Sky?): WeatherStyle =
    rules[part.ruleKey(sky)] ?: part.defaultFor(sky)

internal fun decodeWeatherRules(json: JSONObject?): Map<String, WeatherStyle> = buildMap {
    if (json == null) return@buildMap
    for (part in DayPart.entries) for (sky in Sky.entries + null) {
        val key = part.ruleKey(sky)
        if (json.has(key)) WeatherStyle.entries.firstOrNull { it.name == json.optString(key) }?.let { put(key, it) }
    }
}
