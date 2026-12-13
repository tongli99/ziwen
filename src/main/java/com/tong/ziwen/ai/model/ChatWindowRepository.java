package com.tong.ziwen.ai.model;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import com.tong.ziwen.ai.dto.ChatWindow;
import lombok.RequiredArgsConstructor;

/**
 * 聊天窗口表的表访问层：chat_window 的模板 SQL。归属链校验要用的
 * child_id 列在 {@link WindowRow} 带出，判定本身是业务，留在 UserService。
 */
@Repository
@RequiredArgsConstructor
public class ChatWindowRepository {

    private static final String INSERT_WINDOW =
            "INSERT INTO chat_window(child_id, title) VALUES(?, ?)";
    private static final String FIND_WINDOWS_BY_CHILD =
            "SELECT id, title FROM chat_window WHERE child_id = ? ORDER BY id";
    private static final String FIND_WINDOW_IDS_BY_CHILD =
            "SELECT id FROM chat_window WHERE child_id = ? ORDER BY id";
    private static final String FIND_WINDOW_BY_ID =
            "SELECT id, child_id, title FROM chat_window WHERE id = ?";
    private static final String DELETE_WINDOW_BY_CHILD =
            "DELETE FROM chat_window WHERE id = ? AND child_id = ?";
    private static final String DELETE_WINDOWS_BY_CHILD =
            "DELETE FROM chat_window WHERE child_id = ?";
    private static final String UPDATE_WINDOW_TITLE =
            "UPDATE chat_window SET title = ? WHERE id = ?";

    private static final RowMapper<ChatWindow> WINDOW_MAPPER = (resultSet, rowNumber) ->
            new ChatWindow(resultSet.getLong("id"), resultSet.getString("title"));

    private static final RowMapper<WindowRow> ROW_MAPPER = (resultSet, rowNumber) ->
            new WindowRow(resultSet.getLong("id"), resultSet.getLong("child_id"),
                    resultSet.getString("title"));

    private final JdbcTemplate jdbcTemplate;

    /** 插入窗口行，返回自增 id。 */
    public long insert(long childId, String title) {
        GeneratedKeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(INSERT_WINDOW,
                    Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, childId);
            statement.setString(2, title);
            return statement;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    /** 娃名下全部窗口，按创建顺序。 */
    public List<ChatWindow> listByChild(long childId) {
        return jdbcTemplate.query(FIND_WINDOWS_BY_CHILD, WINDOW_MAPPER, childId);
    }

    /** 按 id 查窗口行（带 child_id，供归属链校验）。 */
    public Optional<WindowRow> findRow(long windowId) {
        return jdbcTemplate.query(FIND_WINDOW_BY_ID, ROW_MAPPER, windowId)
                .stream().findFirst();
    }

    /** 娃名下全部窗口 id，按创建顺序。删娃前拼记忆清单用。 */
    public List<Long> listIdsByChild(long childId) {
        return jdbcTemplate.queryForList(FIND_WINDOW_IDS_BY_CHILD, Long.class, childId);
    }

    /** 删单个窗口行，WHERE 同时校验娃归属，返回影响行数（0 即不是这个娃的窗口）。 */
    public int delete(long windowId, long childId) {
        return jdbcTemplate.update(DELETE_WINDOW_BY_CHILD, windowId, childId);
    }

    /** 删娃时的级联清理：窗口行挂在娃名下，一并删掉。 */
    public void deleteByChild(long childId) {
        jdbcTemplate.update(DELETE_WINDOWS_BY_CHILD, childId);
    }

    /** 更新窗口标题。 */
    public void updateTitle(long windowId, String title) {
        jdbcTemplate.update(UPDATE_WINDOW_TITLE, title, windowId);
    }
}
