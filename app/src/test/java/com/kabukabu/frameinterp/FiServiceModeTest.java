package com.kabukabu.frameinterp;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FiServiceModeTest {

    private static boolean containsMode(int[][] table, int src, int dst) {
        for (int[] m : table) {
            if (m[0] == src && m[1] == dst) return true;
        }
        return false;
    }

    @Test
    public void modesTableMatchesExpectedPairs() {
        int[][] expected = {
            {30, 60}, {45, 90}, {48, 144}, {55, 165}, {60, 120}, {60, 180}
        };
        assertEquals(expected.length, FiService.MODES.length);
        for (int i = 0; i < expected.length; i++) {
            assertArrayEquals(expected[i], FiService.MODES[i]);
            assertTrue(FiService.MODES[i][0] > 0);
            assertTrue(FiService.MODES[i][1] > FiService.MODES[i][0]);
        }
    }

    @Test
    public void cycleModesSubsetExcludes180() {
        int[][] expected = {
            {30, 60}, {45, 90}, {48, 144}, {55, 165}, {60, 120}
        };
        assertEquals(expected.length, FiService.CYCLE_MODES.length);
        for (int i = 0; i < expected.length; i++) {
            assertArrayEquals(expected[i], FiService.CYCLE_MODES[i]);
            assertTrue(containsMode(FiService.MODES, FiService.CYCLE_MODES[i][0], FiService.CYCLE_MODES[i][1]));
        }
        assertFalse(containsMode(FiService.CYCLE_MODES, 60, 180));
    }

    @Test
    public void autoModeBoundaries() {
        assertArrayEquals(new int[]{60, 120}, FiService.autoMode(-1));
        assertArrayEquals(new int[]{60, 120}, FiService.autoMode(0));
        assertArrayEquals(new int[]{30, 60}, FiService.autoMode(1));
        assertArrayEquals(new int[]{30, 60}, FiService.autoMode(30));
        assertArrayEquals(new int[]{30, 60}, FiService.autoMode(37));
        assertArrayEquals(new int[]{45, 90}, FiService.autoMode(38));
        assertArrayEquals(new int[]{45, 90}, FiService.autoMode(45));
        assertArrayEquals(new int[]{45, 90}, FiService.autoMode(51));
        assertArrayEquals(new int[]{60, 120}, FiService.autoMode(52));
        assertArrayEquals(new int[]{60, 120}, FiService.autoMode(60));
        assertArrayEquals(new int[]{60, 120}, FiService.autoMode(120));
    }

    @Test
    public void capModeReturnsOriginalWhenUncappedOrWithinCap() {
        int[] high = {60, 180};
        assertSame(high, FiService.capMode(high, 0));
        assertSame(high, FiService.capMode(high, -1));

        int[] mid = {45, 90};
        assertSame(mid, FiService.capMode(mid, 90));

        int[] standard = {60, 120};
        assertSame(standard, FiService.capMode(standard, 144));
    }

    @Test
    public void capModeCapsWithoutRaisingInputFps() {
        assertArrayEquals(new int[]{60, 120}, FiService.capMode(new int[]{60, 180}, 120));
        assertArrayEquals(new int[]{45, 90}, FiService.capMode(new int[]{55, 165}, 120));
        assertArrayEquals(new int[]{45, 90}, FiService.capMode(new int[]{48, 144}, 120));

        assertArrayEquals(new int[]{45, 90}, FiService.capMode(new int[]{60, 120}, 90));
        assertArrayEquals(new int[]{45, 90}, FiService.capMode(new int[]{60, 180}, 90));
        assertArrayEquals(new int[]{45, 90}, FiService.capMode(new int[]{55, 165}, 90));
        assertArrayEquals(new int[]{45, 90}, FiService.capMode(new int[]{48, 144}, 90));

        assertArrayEquals(new int[]{48, 144}, FiService.capMode(new int[]{60, 180}, 144));
        assertArrayEquals(new int[]{48, 144}, FiService.capMode(new int[]{55, 165}, 144));
        assertArrayEquals(new int[]{55, 165}, FiService.capMode(new int[]{60, 180}, 165));

        assertArrayEquals(new int[]{30, 60}, FiService.capMode(new int[]{45, 90}, 60));
        assertArrayEquals(new int[]{30, 60}, FiService.capMode(new int[]{60, 120}, 60));
    }

    @Test
    public void capModeFallsBackTo30x60WhenNoModeFits() {
        assertArrayEquals(new int[]{30, 60}, FiService.capMode(new int[]{45, 90}, 30));
    }

    @Test
    public void throttleModeCapsOutputAt120WithoutRaisingInput() {
        assertArrayEquals(new int[]{60, 120}, FiService.throttleMode(60));
        assertArrayEquals(new int[]{60, 120}, FiService.throttleMode(120));
        assertArrayEquals(new int[]{45, 90}, FiService.throttleMode(59));
        assertArrayEquals(new int[]{45, 90}, FiService.throttleMode(55));
        assertArrayEquals(new int[]{45, 90}, FiService.throttleMode(48));
        assertArrayEquals(new int[]{45, 90}, FiService.throttleMode(45));
        assertArrayEquals(new int[]{30, 60}, FiService.throttleMode(44));
        assertArrayEquals(new int[]{30, 60}, FiService.throttleMode(30));
        assertArrayEquals(new int[]{30, 60}, FiService.throttleMode(0));
        assertArrayEquals(new int[]{30, 60}, FiService.throttleMode(-1));
    }

    @Test
    public void lowerModeStepsDownWithoutRaisingInput() {
        assertArrayEquals(new int[]{55, 165}, FiService.lowerMode(60, 180));
        assertArrayEquals(new int[]{48, 144}, FiService.lowerMode(55, 165));
        // Must not jump from 48->144 to 60->120.
        assertArrayEquals(new int[]{45, 90}, FiService.lowerMode(48, 144));
        assertArrayEquals(new int[]{45, 90}, FiService.lowerMode(60, 120));
        assertArrayEquals(new int[]{30, 60}, FiService.lowerMode(45, 90));

        assertNotNull(FiService.lowerMode(45, 90));
        assertNull(FiService.lowerMode(30, 60));
        assertNull(FiService.lowerMode(0, 60));
        assertNull(FiService.lowerMode(60, 60));
    }
}
