package com.tong.ziwen.ai.model;

import com.tong.ziwen.ai.dto.ChildProfile;

/**
 * 娃表行载体：比对外暴露的 {@link ChildProfile} 多一个 parent_id，供归属校验用。
 */
public record ChildRow(long id, long parentId, String nickname) {
}
