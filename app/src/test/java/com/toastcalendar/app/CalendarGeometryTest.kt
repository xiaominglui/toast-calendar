package com.toastcalendar.app

import com.toastcalendar.app.calendar.CalendarGeometry
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class CalendarGeometryTest {
    @Test fun allZoomCoordinatesRoundTripAcrossLeapYear() {
        val g = CalendarGeometry(720.0)
        for (level in 0..50) for (offset in -80..80) {
            val date = LocalDate.of(2024,2,29).plusDays(offset.toLong()).toEpochDay() + .37
            val z = level/10.0
            assertEquals(date, g.inverse(g.world(date,z),z),1e-8)
        }
    }
    @Test fun pinchKeepsTimeUnderMovingFingersAcrossAllLevels() {
        val g = CalendarGeometry(720.0)
        val anchor = g.timeAt(291.0)
        for (i in 0..50) {
            val focal = 291.0 + i
            g.zoomAround(i/10.0,focal,anchor)
            assertEquals(anchor,g.timeAt(focal),1e-8)
        }
    }
    @Test fun monthBoundariesAreContinuousAndMonotonic() {
        val g = CalendarGeometry(720.0)
        val march = LocalDate.of(2024,3,1).toEpochDay().toDouble()
        for (level in 0..50) {
            assertTrue(g.world(march-.00001,level/10.0)<g.world(march,level/10.0))
            assertTrue(g.world(march+.00001,level/10.0)>g.world(march,level/10.0))
        }
    }
    @Test fun negativeDatesAndPixelScrollAreReversible() {
        val g = CalendarGeometry(640.0)
        g.zoom=.2
        g.topTime=LocalDate.of(1999,12,31).toEpochDay().toDouble()
        val before=g.topTime
        g.scrollBy(-321.8);g.scrollBy(321.8)
        assertEquals(before,g.topTime,1e-8)
    }
}
