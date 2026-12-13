package com.tong.ziwen.ai.model;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import com.tong.ziwen.ai.dto.ChildProfile;
import lombok.RequiredArgsConstructor;

/**
 * 娃档案表的表访问层：child_profile 的模板 SQL。归属校验要用的 parent_id
 * 列在 {@link ChildRow} 带出，判定本身是业务，留在 UserService。
 */
@Repository
@RequiredArgsConstructor
public class ChildRepository {

    private static final String INSERT_CHILD =
            "INSERT INTO child_profile(parent_id, nickname) VALUES(?, ?)";
    private static final String FIND_CHILDREN_BY_PARENT =
            "SELECT id, nickname FROM child_profile WHERE parent_id = ? ORDER BY id";
    private static final String FIND_CHILD_BY_ID =
            "SELECT id, parent_id, nickname FROM child_profile WHERE id = ?";
    private static final String DELETE_CHILD =
            "DELETE FROM child_profile WHERE id = ? AND parent_id = ?";

    private static final RowMapper<ChildProfile> PROFILE_MAPPER = (resultSet, rowNumber) ->
            new ChildProfile(resultSet.getLong("id"), resultSet.getString("nickname"));

    private static final RowMapper<ChildRow> ROW_MAPPER = (resultSet, rowNumber) ->
            new ChildRow(resultSet.getLong("id"), resultSet.getLong("parent_id"),
                    resultSet.getString("nickname"));

    private final JdbcTemplate jdbcTemplate;

    /**
     * 插入娃行，返回自增 id。撞 (parent_id, nickname) 唯一索引时
     * {@code DuplicateKeyException} 原样上抛，由业务层翻译文案。
     */
    public long insert(long parentId, String nickname) {
        GeneratedKeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(INSERT_CHILD,
                    Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, parentId);
            statement.setString(2, nickname);
            return statement;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    /** 家长名下全部娃，按创建顺序。 */
    public List<ChildProfile> listByParent(long parentId) {
        return jdbcTemplate.query(FIND_CHILDREN_BY_PARENT, PROFILE_MAPPER, parentId);
    }

    /** 按 id 查娃行（带 parent_id，供归属校验）。 */
    public Optional<ChildRow> findRow(long childId) {
        return jdbcTemplate.query(FIND_CHILD_BY_ID, ROW_MAPPER, childId)
                .stream().findFirst();
    }

    /** 删娃行，WHERE 同时校验家长归属，返回影响行数（0 即不是这家娃）。 */
    public int delete(long childId, long parentId) {
        return jdbcTemplate.update(DELETE_CHILD, childId, parentId);
    }
}
