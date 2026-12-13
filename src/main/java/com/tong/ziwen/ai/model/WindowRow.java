package com.tong.ziwen.ai.model;

import com.tong.ziwen.ai.dto.ChatWindow;

/**
 * 窗口表行载体：比对外暴露的 {@link ChatWindow} 多一个 child_id，
 * 供 窗口→娃→家长 归属链校验用。
 */
public record WindowRow(long id, long childId, String title) {
}
