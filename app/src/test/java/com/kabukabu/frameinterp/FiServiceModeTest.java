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

    @Test
    public void estimateOutFpsScalesInputByRatio() {
        // MEMC inserts after SurfaceFlinger: output = native x ratio.
        assertEquals(120, FiService.estimateOutFps(60, 60, 120, 0));
        assertEquals(104, FiService.estimateOutFps(52, 60, 120, 0));
        assertEquals(90, FiService.estimateOutFps(45, 45, 90, 0));
        assertEquals(144, FiService.estimateOutFps(48, 48, 144, 0));
        assertEquals(132, FiService.estimateOutFps(44, 48, 144, 0));
        assertEquals(165, FiService.estimateOutFps(55, 55, 165, 0));
    }

    @Test
    public void estimateOutFpsCapsAtDstAndPanel() {
        // Input above the mode's src must not exceed the target.
        assertEquals(120, FiService.estimateOutFps(90, 60, 120, 0));
        // Panel cap wins over dst.
        assertEquals(120, FiService.estimateOutFps(55, 55, 165, 120));
        assertEquals(144, FiService.estimateOutFps(60, 60, 180, 144));
    }

    @Test
    public void estimateOutFpsRejectsNonInterpolating() {
        assertEquals(-1, FiService.estimateOutFps(60, 0, 0, 0));
        assertEquals(-1, FiService.estimateOutFps(60, 60, 60, 0));
        assertEquals(-1, FiService.estimateOutFps(-1, 60, 120, 0));
        assertEquals(-1, FiService.estimateOutFps(0, 60, 120, 0));
    }

    @Test
    public void parseTimestatsPrefersSurfaceViewAndReadsGlobalAndRefresh() {
        String dump = "SurfaceFlinger TimeStats:\n"
                + "statsStart = 1000\n"
                + "statsEnd = 2000\n"
                + "totalFrames = 121\n"
                + "missedFrames = 0\n"
                + "displayConfigStats is as below:\n"
                + "120fps=900ms 60fps=100ms \n"
                + "presentToPresent histogram is as below:\n"
                + "8ms=100 16ms=20 \n"
                + "\nlayerName = com.example.game/com.example.game.MainActivity#0\n"
                + "packageName = com.example.game\n"
                + "totalFrames = 118\n"
                + "averageFPS = 118.0\n"
                + "\nlayerName = SurfaceView[com.example.game/com.example.game.MainActivity]@0(BLAST)#1\n"
                + "packageName = com.example.game\n"
                + "totalFrames = 60\n"
                + "averageFPS = 60.0\n"
                + "\nlayerName = StatusBar#0\n"
                + "packageName = com.android.systemui\n"
                + "totalFrames = 30\n";
        int[] r = FiService.parseTimestats(dump, "com.example.game");
        assertEquals(60, r[0]);   // SurfaceView scene, not the 118 UI layer
        assertEquals(121, r[1]);  // global present count
        assertEquals(114, r[2]);  // (120*900 + 60*100) / 1000
    }

    @Test
    public void parseTimestatsFallsBackToBusiestPackageLayer() {
        String dump = "SurfaceFlinger TimeStats:\n"
                + "totalFrames = 90\n"
                + "\nlayerName = com.example.game/com.example.game.MainActivity#0\n"
                + "totalFrames = 45\n"
                + "\nlayerName = com.other.app/com.other.app.Main#0\n"
                + "totalFrames = 80\n";
        int[] r = FiService.parseTimestats(dump, "com.example.game");
        assertEquals(45, r[0]);
        assertEquals(90, r[1]);
        assertEquals(-1, r[2]);
    }
}
