package com.tong.ziwen.auth.model;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

/**
 * 家长账号表的表访问层：parent_account 的模板 SQL。密码校验、防枚举文案
 * 是业务，留在 AccountService。
 */
@Repository
@RequiredArgsConstructor
public class ParentAccountRepository {

    private static final String FIND_PARENT_BY_USERNAME =
            "SELECT id, username, password_hash FROM parent_account WHERE username = ?";
    private static final String INSERT_PARENT =
            "INSERT INTO parent_account(username, password_hash) VALUES(?, ?)";

    private static final RowMapper<ParentAccount> ROW_MAPPER = (resultSet, rowNumber) ->
            new ParentAccount(
                    resultSet.getLong("id"),
                    resultSet.getString("username"),
                    resultSet.getString("password_hash"));

    private final JdbcTemplate jdbcTemplate;

    /**
     * 插入家长行，返回自增 id。撞 username 上的 UNIQUE 约束时
     * {@code DuplicateKeyException} 原样上抛，由业务层翻译文案。
     *
     * <p>取新 id 走 JDBC 的 {@code getGeneratedKeys}（{@link GeneratedKeyHolder}），
     * 不走 {@code SELECT last_insert_rowid()}：后者查的是“当前连接”的最后插入，
     * 连接池里多请求并发时两家的 INSERT 互相串 id；前者跟着这条语句走，不串。</p>
     */
    public long insert(String username, String passwordHash) {
        GeneratedKeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(INSERT_PARENT,
                    Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, username);
            statement.setString(2, passwordHash);
            return statement;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    /** 按用户名查家长行；不存在返回 empty。 */
    public Optional<ParentAccount> findByUsername(String username) {
        return jdbcTemplate.query(FIND_PARENT_BY_USERNAME, ROW_MAPPER, username)
                .stream().findFirst();
    }
}
