package com.syndicate.app

import com.syndicate.app.data.model.TimeWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimeWindowTest {

    private fun assertReads(input: String, expected: String) = assertEquals(input, expected, TimeWindow.normalize(input))

    @Test
    fun readsTwentyFourHourRanges() {
        assertReads("16:00 - 17:30", "16:00 - 17:30")
        assertReads("9:05-10:00", "09:05 - 10:00")
        assertReads("16:00 to 17:30", "16:00 - 17:30")
        assertReads("16.00 – 17.30", "16:00 - 17:30")
        assertReads("  16:00 until 17:30 ", "16:00 - 17:30")
    }

    @Test
    fun readsTwelveHourRanges() {
        assertReads("5pm - 6pm", "17:00 - 18:00")
        assertReads("5PM to 6:30PM", "17:00 - 18:30")
        assertReads("5:30 p.m. - 7 p.m.", "17:30 - 19:00")
        assertReads("12am - 1am", "00:00 - 01:00")
        assertReads("12pm - 1pm", "12:00 - 13:00")
    }

    @Test
    fun infersTheMissingHalfOfTheDay() {
        assertReads("5-6pm", "17:00 - 18:00")
        assertReads("11-1pm", "11:00 - 13:00")
        assertReads("10-12pm", "10:00 - 12:00")
        assertReads("10-12am", "22:00 - 00:00")
        assertReads("5pm-6", "17:00 - 18:00")
        assertReads("11am - 1", "11:00 - 13:00")
        assertReads("11pm - 1", "23:00 - 01:00")
        assertReads("14:00 - 5pm", "14:00 - 17:00")
    }

    @Test
    fun allowsRangesAcrossMidnight() {
        assertReads("23:00 - 01:00", "23:00 - 01:00")
        assertReads("11pm - 1am", "23:00 - 01:00")
    }

    @Test
    fun rejectsWhatItCannotRead() {
        listOf(
            "", "tomorrow", "5", "5 - 6", "25:00 - 26:00", "16:60 - 17:00", "13pm - 14pm",
            "0am - 1am", "24:00 - 25:00", "16:00 - 16:00", "5pm - 5pm", "5pm 6pm"
        ).forEach { assertNull(it, TimeWindow.normalize(it)) }
    }
}
