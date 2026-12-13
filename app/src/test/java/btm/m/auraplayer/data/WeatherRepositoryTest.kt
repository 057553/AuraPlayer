package btm.m.auraplayer.data

import btm.m.auraplayer.playback.Sky
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WeatherRepositoryTest {
    @Test fun sourceKeepsOnlyRoundedCoordinates() {
        val place = WeatherPlace.of(31.23455, -121.47788)!!
        assertEquals(31.23, place.latitude, .00001)
        assertEquals(-121.48, place.longitude, .00001)
        assertNull(WeatherPlace.of(91.0, 0.0))
        assertNull(WeatherPlace.of(Double.NaN, 0.0))
        val source = WeatherSource(place, "https://example.org/v1/forecast", key = "sample")
        assertEquals(source, WeatherSource.decode(source.encode()))
        assertTrue(source.valid)
        assertFalse(source.copy(forecast = "http://example.org").valid)
        assertFalse(source.copy(search = "https://example.org/search?key=abc").valid)
    }

    @Test fun readsOpenMeteoReportAndRejectsUnknownCodes() {
        val json = JSONObject("""{"timezone":"Europe/Berlin","current":{"weather_code":61,"temperature_2m":2.4}}""")
        val report = parseWeather(json)
        assertEquals(Sky.RAIN, report.sky)
        assertEquals("Europe/Berlin", report.zone.id)
        assertEquals(2.4, report.temperature!!, .001)
        assertEquals(Sky.STORM, Sky.fromCode(95))
        assertEquals(Sky.SNOW, Sky.fromCode(85))
        assertNull(Sky.fromCode(-1))
    }
}
