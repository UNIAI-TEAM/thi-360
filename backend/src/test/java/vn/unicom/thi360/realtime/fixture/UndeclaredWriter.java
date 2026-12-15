package vn.unicom.thi360.realtime.fixture;

import org.springframework.jdbc.core.JdbcTemplate;

public class UndeclaredWriter {

    private final JdbcTemplate jdbcTemplate;

    public UndeclaredWriter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void save(String id) {
        jdbcTemplate.update("INSERT INTO attempt.attempt (id) VALUES (?)", id);
    }
}
