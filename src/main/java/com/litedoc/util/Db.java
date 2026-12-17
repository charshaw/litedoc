package com.litedoc.util;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;

@Component
public class Db {
    private final JdbcTemplate jdbcTemplate;

    public Db(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long insert(String sql, Object... args) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            bind(ps, args);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("数据库未返回新增记录的主键");
        }
        return key.longValue();
    }

    private void bind(PreparedStatement ps, Object[] args) throws java.sql.SQLException {
        for (int i = 0; i < args.length; i++) {
            Object value = args[i];
            if (value instanceof LocalDateTime) {
                ps.setTimestamp(i + 1, Timestamp.valueOf((LocalDateTime) value));
            } else if (value instanceof Boolean) {
                ps.setInt(i + 1, ((Boolean) value) ? 1 : 0);
            } else {
                ps.setObject(i + 1, value);
            }
        }
    }
}

