package vn.unicom.thi360.reporting.export;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class CsvCellsTest {
    @Test void textIsInertEvenAfterWhitespaceAndControlsButMoneyStaysNumeric() {
        var csv = new CsvCells(5);
        csv.row("t", "v");
        for (String op : new String[]{"=", "+", "-", "@"})
            csv.row(" \t\r" + op + "Việt,\"thu\"\nx", -70000L);
        String file = new String(csv.bytes(), StandardCharsets.UTF_8);
        for (String op : new String[]{"=", "+", "-", "@"})
            assertTrue(file.contains("\"' \t\r" + op + "Việt,\"\"thu\"\"\nx\",-70000\r\n"), file);
    }
    @Test void missingAndZeroStayDistinctAndLimitNeverSilentlyTruncates() {
        var csv = new CsvCells(2);
        csv.row("value");
        csv.row((Object)null);
        csv.row(0L);
        assertEquals("value\r\n\r\n0\r\n", new String(csv.bytes(), StandardCharsets.UTF_8));
        assertThrows(CsvCells.Limit.class, () -> csv.row(1L));
    }
}
