package com.tong.ziwen.ai.service;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;

import com.tong.ziwen.ai.dto.DictationWord;
import com.tong.ziwen.ai.dto.MistakeEntry;
import com.tong.ziwen.ai.model.MistakeRepository;
import com.tong.ziwen.common.exception.BizException;
import lombok.RequiredArgsConstructor;

/**
 * 错词本（v0.6.3 起）：判错的词的记错清单，SQL 在 model 层的
 * {@link MistakeRepository}。娃维度的隔离（childId）复用 v0.5 的归属链：
 * 调用方（DictationService / UserService）先做完归属校验再进来，本类不设门禁。
 *
 * <p>本子只记"错了多少次、最近什么时候错的"</p>
 */
@Service
@RequiredArgsConstructor
public class MistakeService {

    private final MistakeRepository mistakeRepository;

    /**
     * 记一次错：入册，或在册的刷时间、加错次。
     *
     * <p>家长词表的条目可能是词语：拼音没补上落空串、课序落 0，占位值进
     * NOT NULL 列。</p>
     */
    public void recordWrong(long childId, DictationWord word, int lessonNo) {
        mistakeRepository.upsert(childId, word.text(),
                word.pinyin() == null ? "" : word.pinyin(), lessonNo,
                LocalDateTime.now());
    }

    /**
     * 记一次对：在册的出本——刚考对了就是过关证据。不在册的删 0 行，
     * 等于不动。
     */
    public void removeIfBooked(long childId, String hanzi) {
        mistakeRepository.delete(childId, hanzi);
    }

    /**
     * 错词本列表：最近错的排最前。什么时候重听家长定，本子只管记录。
     */
    public List<MistakeEntry> list(long childId) {
        return mistakeRepository.findAll(childId).stream()
                .map(row -> new MistakeEntry(
                        row.hanzi(),
                        row.pinyin(),
                        row.lessonNo(),
                        row.wrongCount(),
                        row.lastWrongAt()))
                .toList();
    }

    /** 家长移出（"已掌握了"）：出本的例外永远留给家长。 */
    public void remove(long childId, String hanzi) {
        int deletedRows = mistakeRepository.delete(childId, hanzi);
        if (deletedRows == 0) {
            throw new BizException("错词本里没有这个词");
        }
    }
}
