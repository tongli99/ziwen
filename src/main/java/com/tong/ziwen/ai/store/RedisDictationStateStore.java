package com.tong.ziwen.ai.store;

import java.util.Optional;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tong.ziwen.ai.config.AiProperties;
import com.tong.ziwen.ai.dto.DictationState;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 听写状态的 Redis 实现：一个娃一个 key，整段状态序列化成 JSON 读写。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisDictationStateStore implements DictationStateStore {

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AiProperties properties;

    @Override
    public Optional<DictationState> find(long parentId, long childId) {
        String json = redisTemplate.opsForValue().get(keyOf(parentId, childId));
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, DictationState.class));
        } catch (Exception e) {
            // 状态损坏不致命：当作没有听写，重新开一场即可，别让一段坏 JSON 卡死功能
            log.warn("听写状态反序列化失败，当作没有进行中的听写, parentId={}, childId={}",
                    parentId, childId, e);
            return Optional.empty();
        }
    }

    @Override
    public boolean saveIfAbsent(long parentId, long childId, DictationState state) {
        try {
            // SETNX + TTL：key 不存在才写入，写不上说明已有一场——开场占座的原子性
            Boolean created = redisTemplate.opsForValue().setIfAbsent(keyOf(parentId, childId),
                    objectMapper.writeValueAsString(state),
                    properties.getDictation().getStateTtl());
            return Boolean.TRUE.equals(created);
        } catch (Exception e) {
            throw new IllegalStateException("听写状态保存失败", e);
        }
    }

    @Override
    public void save(long parentId, long childId, DictationState state) {
        try {
            redisTemplate.opsForValue().set(keyOf(parentId, childId),
                    objectMapper.writeValueAsString(state),
                    properties.getDictation().getStateTtl());
        } catch (Exception e) {
            throw new IllegalStateException("听写状态保存失败", e);
        }
    }

    @Override
    public void delete(long parentId, long childId) {
        redisTemplate.delete(keyOf(parentId, childId));
    }

    /** 完整 key = 前缀 + parentId:childId，如 {@code ziwen:dictation:1:2}。 */
    private String keyOf(long parentId, long childId) {
        return properties.getDictation().getKeyPrefix() + parentId + ":" + childId;
    }
}
