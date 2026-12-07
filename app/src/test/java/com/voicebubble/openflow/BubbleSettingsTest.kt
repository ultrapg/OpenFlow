/*
 * Copyright 2026 OpenFlow Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.voicebubble.openflow

import com.voicebubble.openflow.overlay.BubbleStyle
import com.voicebubble.openflow.overlay.FloatingBubbleService
import com.voicebubble.openflow.settings.ModelSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleSettingsTest {

    @Test
    fun `BubbleStyle parses known IDs and falls back to SQUIRCLE`() {
        assertEquals(BubbleStyle.SQUIRCLE, BubbleStyle.DEFAULT)
        assertEquals(5, BubbleStyle.entries.size)
        assertEquals(BubbleStyle.entries.size, BubbleStyle.entries.map { it.id }.distinct().size)

        BubbleStyle.entries.forEach { style ->
            assertTrue(style.id.isNotBlank())
            assertTrue(style.label.isNotBlank())
            assertEquals(style, BubbleStyle.fromId(style.id))
            assertEquals(style, BubbleStyle.fromId(style.id.uppercase()))
            assertEquals(style, BubbleStyle.fromId("  ${style.id}  "))
        }

        assertEquals(BubbleStyle.SQUIRCLE, BubbleStyle.fromId(null))
        assertEquals(BubbleStyle.SQUIRCLE, BubbleStyle.fromId(""))
        assertEquals(BubbleStyle.SQUIRCLE, BubbleStyle.fromId("   "))
        assertEquals(BubbleStyle.SQUIRCLE, BubbleStyle.fromId("unknown-style"))
    }

    @Test
    fun `sanitizeBubbleSize clamps to 28-80 dp and guards non-finite values`() {
        assertEquals(28f, FloatingBubbleService.MIN_BUBBLE_SIZE_DP, 0.001f)
        assertEquals(80f, FloatingBubbleService.MAX_BUBBLE_SIZE_DP, 0.001f)
        assertEquals(52f, FloatingBubbleService.DEFAULT_BUBBLE_SIZE_DP, 0.001f)

        assertEquals(28f, FloatingBubbleService.sanitizeBubbleSize(0f), 0.001f)
        assertEquals(28f, FloatingBubbleService.sanitizeBubbleSize(10f), 0.001f)
        assertEquals(28f, FloatingBubbleService.sanitizeBubbleSize(27.9f), 0.001f)
        assertEquals(28f, FloatingBubbleService.sanitizeBubbleSize(28f), 0.001f)
        assertEquals(36f, FloatingBubbleService.sanitizeBubbleSize(36f), 0.001f)
        assertEquals(52f, FloatingBubbleService.sanitizeBubbleSize(52f), 0.001f)
        assertEquals(80f, FloatingBubbleService.sanitizeBubbleSize(80f), 0.001f)
        assertEquals(80f, FloatingBubbleService.sanitizeBubbleSize(120f), 0.001f)

        assertEquals(52f, FloatingBubbleService.sanitizeBubbleSize(Float.NaN), 0.001f)
        assertEquals(52f, FloatingBubbleService.sanitizeBubbleSize(Float.POSITIVE_INFINITY), 0.001f)
        assertEquals(52f, FloatingBubbleService.sanitizeBubbleSize(Float.NEGATIVE_INFINITY), 0.001f)
    }

    @Test
    fun `ModelSettings defaults to Off AI summary without Instant Cleanup`() {
        assertEquals("Off", ModelSettings().aiSectionSummaryLabel)
    }
}
