package com.tong.ziwen.ai.store;

import java.util.Optional;

import com.tong.ziwen.ai.dto.DictationState;

/**
 * 听写状态的存取接口：一位家长名下一个娃最多一场听写。
 *
 * <p>接口与实现分离，状态机逻辑只依赖"存取"这个动作，状态存 Redis 还是存内存是实现细节，
 * 换存储不动状态机一行代码。</p>
 */
public interface DictationStateStore {

    /** 取当前听写状态；没有（没开始过 / 已过期）返回 empty。 */
    Optional<DictationState> find(long parentId, long childId);

    /**
     * 不存在时才写入（原子的"占座"）：落进去返回 true，key 已被占用返回 false。
     *
     * <p>开场闸的原子性靠它：find（空）→ save（覆盖）两步之间要是插进另一场
     * 开场，后到的就会悄悄覆盖先到的。占座一步落定，谁先到谁占住，后到的
     * 走"已有一场"的拒绝分支。</p>
     */
    boolean saveIfAbsent(long parentId, long childId, DictationState state);

    /** 保存（新增或覆盖）听写状态，保存即刷新存活时间。 */
    void save(long parentId, long childId, DictationState state);

    /** 删除听写状态。 */
    void delete(long parentId, long childId);
}
