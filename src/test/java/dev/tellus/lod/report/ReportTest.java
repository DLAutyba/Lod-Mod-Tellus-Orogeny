package dev.tellus.lod.report;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportTest {
    @Test
    void whoThePlayerIsStaysOut() {
        List<String> out = Scrub.clean(List.of(
                "C:\\Users\\Ivan\\AppData\\.minecraft", "/home/ivan/mc Ivan said", "--accessToken abc.def --username Ivan",
                "connect to 192.168.1.5:25565", "token eyJhbGciOi.eyJzdWIi.c2ln"), "Ivan", "/home/ivan");
        String all = String.join("\n", out);
        assertTrue(!all.toLowerCase().contains("ivan") && !all.contains("abc.def") && !all.contains("192.168") && !all.contains("eyJ"), all);
    }

    @Test
    void theVersionOfJavaIsNoAddress() {
        assertEquals(List.of("Java 21.0.13.1"), Scrub.clean(List.of("Java 21.0.13.1"), "Ivan", "/home/ivan"));
    }

    @Test
    void frameRateAndTheOnePercentLow() {
        long[] times = new long[100];
        java.util.Arrays.fill(times, 10_000_000L);
        times[0] = 100_000_000L;
        assertEquals("92 fps, 1% low 10 fps, slowest frame 100 ms (100 frames)", Frames.summary(times));
    }
}
