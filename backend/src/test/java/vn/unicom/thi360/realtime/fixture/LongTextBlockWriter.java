package vn.unicom.thi360.realtime.fixture;

import org.springframework.jdbc.core.JdbcTemplate;

public class LongTextBlockWriter {

    private final JdbcTemplate jdbcTemplate;

    public LongTextBlockWriter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private static String longSystemPrompt() {
        return """
                Line 01: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 02: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 03: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 04: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 05: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 06: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 07: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 08: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 09: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 10: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 11: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 12: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 13: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 14: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 15: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 16: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 17: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 18: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 19: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 20: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 21: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 22: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 23: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 24: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 25: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 26: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 27: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 28: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 29: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 30: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 31: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 32: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 33: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 34: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 35: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 36: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 37: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 38: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 39: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 40: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 41: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 42: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 43: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 44: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                Line 45: This fixture intentionally embeds a multi-thousand-character Java text block to reproduce regex stack overflow and backtracking.
                """;
    }

    private static String mediumPrompt() {
        return """
                Medium block line 01: triggers catastrophic backtracking when whitespace is nested inside METHOD_HEADER quantifiers.
                Medium block line 02: triggers catastrophic backtracking when whitespace is nested inside METHOD_HEADER quantifiers.
                Medium block line 03: triggers catastrophic backtracking when whitespace is nested inside METHOD_HEADER quantifiers.
                Medium block line 04: triggers catastrophic backtracking when whitespace is nested inside METHOD_HEADER quantifiers.
                Medium block line 05: triggers catastrophic backtracking when whitespace is nested inside METHOD_HEADER quantifiers.
                Medium block line 06: triggers catastrophic backtracking when whitespace is nested inside METHOD_HEADER quantifiers.
                Medium block line 07: triggers catastrophic backtracking when whitespace is nested inside METHOD_HEADER quantifiers.
                Medium block line 08: triggers catastrophic backtracking when whitespace is nested inside METHOD_HEADER quantifiers.
                """;
    }

    public void recordTask(String id) {
        jdbcTemplate.update(
                """
                INSERT INTO ai.task (id, state)
                VALUES (?, 'REQUESTED')
                """,
                id);
    }

    void markTaskRunning(String id) {
        jdbcTemplate.update("UPDATE ai.task SET state = 'RUNNING' WHERE id = ?", id);
    }
}
