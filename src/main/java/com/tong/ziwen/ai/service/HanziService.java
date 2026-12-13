package com.tong.ziwen.ai.service;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.tong.ziwen.ai.dto.HanziEntry;
import com.tong.ziwen.ai.model.HanziRepository;
import lombok.RequiredArgsConstructor;

/**
 * 生字表查询（v0.4 起）：只读白名单，SQL 预定义在 model 层的
 * {@link HanziRepository}，占位符传参，模型永远不接触 SQL——
 * 它只负责从孩子的话里抽出“哪个字/哪一课”。这是与古诗 RAG 并存的另一条检索路：
 * 字→课是精确的键值事实，同音字、形近字经不起向量“近似”，必须精确匹配。
 */
@Service
@RequiredArgsConstructor
public class HanziService {

    private final HanziRepository hanziRepository;

    /**
     * 按字查出现过的所有课。同字多课是真实情形（如“底”先后出现在两课），
     * 返回整个列表并按课序排序，调用方拿到几条就报几条。
     */
    public List<HanziEntry> findByHanzi(String hanzi) {
        return hanziRepository.findByHanzi(hanzi);
    }

    /**
     * 按课列出全部生字。库里没有“课本上的原始顺序”这一列，按字排序保证输出稳定可测。
     */
    public List<HanziEntry> findByLesson(int lessonNo) {
        return hanziRepository.findByLesson(lessonNo);
    }

    /**
     * 已录入的课序范围（空表返回 empty）。课序越界的兜底提示要用：
     * “第 9 课没查到，表里录的是第 1~4 课”比干巴巴的“没查到”更能引导模型追问。
     */
    public Optional<int[]> lessonRange() {
        return hanziRepository.lessonRange();
    }

    /**
     * 已录入生字的课序全表（去重、升序）。听写选课的数据源（v0.6 起）：
     * 只列真录过的课，没录的课根本不出现，比“1~N 连续给一排”诚实。
     */
    public List<Integer> listLessons() {
        return hanziRepository.listLessons();
    }
}
