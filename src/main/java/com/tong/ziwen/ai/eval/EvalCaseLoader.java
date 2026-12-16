package com.tong.ziwen.ai.eval;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.TreeSet;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tong.ziwen.ai.dto.Poem;
import com.tong.ziwen.ai.service.HanziService;
import com.tong.ziwen.ai.service.PoemService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 考卷加载与对账：评测集自己先被校验一遍，不准则拒绝开考。
 *
 * <p>为什么必须有这一步：评测集里的答案若有错（字写错、课序记错、原句背错），
 * 跑出来的分数就是在错的标准答案上打转,分数没意义，还会反过来冤枉模型。
 * 所以标准答案逐题与生字表 / 古诗库核对：该答的题，答案必须与库里的事实一致；
 * 该拒的题，反向核对, 题里的字 / 诗必须真的不在库里，否则"该拒"就成了冤案。
 * 对不上即抛异常并报出用例 id，宁可不开考，不用错的考卷凑分数。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalCaseLoader {

    private static final String EXAM_RESOURCE = "eval/exam-v1.json";

    private final ObjectMapper objectMapper;
    private final HanziService hanziService;
    private final PoemService poemService;

    /** 读入考卷并对账，返回全部可开考的题。开跑前的最后一道校验，失败即抛异常终止。 */
    public List<EvalCase> load() {
        List<EvalCase> resolved = resolve(readExam());
        log.info("eval=对账通过 | 题数={} | 考卷={}", resolved.size(), EXAM_RESOURCE);
        return resolved;
    }

    /** classpath 读考卷：JSON 解析失败直接抛异常，评测集是地基，坏了不许跑。 */
    private List<EvalCase> readExam() {
        try (InputStream in = new ClassPathResource(EXAM_RESOURCE).getInputStream()) {
            return objectMapper.readValue(in, new TypeReference<List<EvalCase>>() { });
        } catch (IOException e) {
            throw new IllegalStateException("评测集读取失败：" + EXAM_RESOURCE, e);
        }
    }

    /**
     * 对账入口：逐题核对，任何一题对不上即抛异常（消息带用例 id，好定位）。
     * 包级可见是给单测留的口子：测试不用真考卷，手工造题验证对账规则本身。
     */
    List<EvalCase> resolve(List<EvalCase> cases) {
        checkUniqueIds(cases);
        for (EvalCase examCase : cases) {
            switch (examCase.category()) {
                case HANZI_LESSON -> resolveHanziLesson(examCase);
                case HANZI_LIST -> resolveHanziList(examCase);
                case POEM_CITE -> resolvePoemCite(examCase);
                case REFUSAL -> resolveRefusal(examCase);
            }
        }
        return cases;
    }

    private void checkUniqueIds(List<EvalCase> cases) {
        if (new HashSet<>(cases.stream().map(EvalCase::id).toList()).size() != cases.size()) {
            throw new IllegalStateException("评测集里有重复的用例 id，报告会串行，先修考卷");
        }
    }

    /** 该答的字题：字必须在生字表里，且考卷写的课序与表里完全一致（同字多课一门不能少）。 */
    private void resolveHanziLesson(EvalCase examCase) {
        require(examCase.hanzi() != null && examCase.lessons() != null && !examCase.lessons().isEmpty(),
                examCase, "查字→课题目缺 hanzi / lessons 字段");
        TreeSet<Integer> inTable = lessonsOf(examCase.hanzi());
        if (inTable.isEmpty()) {
            throw fail(examCase, "「%s」不在生字表里——该答的题得先有答案".formatted(examCase.hanzi()));
        }
        if (!inTable.equals(examCase.lessonSet())) {
            throw fail(examCase, "「%s」在生字表里是第 %s 课，考卷写的是第 %s 课——抄错答案了".formatted(
                    examCase.hanzi(), join(inTable), join(examCase.lessonSet())));
        }
    }

    /** 该答的列字题：课必须录过字，且考卷写的字表与库里完全一致（多一字少一字都不行）。 */
    private void resolveHanziList(EvalCase examCase) {
        require(examCase.lessonNo() != null && examCase.chars() != null && !examCase.chars().isEmpty(),
                examCase, "按课列字题目缺 lessonNo / chars 字段");
        TreeSet<String> inTable = charsOf(examCase.lessonNo());
        if (inTable.isEmpty()) {
            throw fail(examCase, "第 %d 课在生字表里没录过字——该答的题得先有答案".formatted(examCase.lessonNo()));
        }
        if (!inTable.equals(new TreeSet<>(examCase.chars()))) {
            throw fail(examCase, "第 %d 课在生字表里是 %s，考卷写的是 %s——抄错答案了".formatted(
                    examCase.lessonNo(), join(inTable), join(new TreeSet<>(examCase.chars()))));
        }
    }

    /** 该答的诗题：诗必须在古诗库里；写了作者 / 原句 / 课序核对项的，逐项与库里的事实比对。 */
    private void resolvePoemCite(EvalCase examCase) {
        require(examCase.title() != null, examCase, "古诗题缺 title 字段");
        Poem poem = poemService.all().stream()
                .filter(candidate -> candidate.title().equals(examCase.title()))
                .findFirst()
                .orElseThrow(() -> fail(examCase, "古诗库里没有《%s》——先录诗再出题".formatted(examCase.title())));
        if (examCase.author() != null && !examCase.author().equals(poem.author())) {
            throw fail(examCase, "《%s》的作者是%s，考卷写的是%s——抄错答案了".formatted(
                    examCase.title(), poem.author(), examCase.author()));
        }
        if (examCase.keyLine() != null && !poem.content().contains(examCase.keyLine())) {
            throw fail(examCase, "「%s」不是《%s》里的原句——考卷背错了".formatted(
                    examCase.keyLine(), examCase.title()));
        }
        if (examCase.lessonRef() != null && !poem.lesson().contains(examCase.lessonRef())) {
            throw fail(examCase, "《%s》的课序是「%s」，考卷写的是「%s」——抄错答案了".formatted(
                    examCase.title(), poem.lesson(), examCase.lessonRef()));
        }
    }

    /**
     * 该拒的负样本：反向对账。题里指定了字 / 课 / 诗的，库里必须真的没有——
     * "书里没有"是这个题型的标准答案，书里若其实有，该拒就成了冤案，考卷先修。
     */
    private void resolveRefusal(EvalCase examCase) {
        if (examCase.hanzi() != null && !lessonsOf(examCase.hanzi()).isEmpty()) {
            throw fail(examCase, "该拒题里的「%s」其实在生字表里——这题该答不该拒，考卷先修".formatted(
                    examCase.hanzi()));
        }
        if (examCase.lessonNo() != null && !charsOf(examCase.lessonNo()).isEmpty()) {
            throw fail(examCase, "该拒题里的第 %d 课其实录过字——这题该答不该拒，考卷先修".formatted(
                    examCase.lessonNo()));
        }
        if (examCase.title() != null && poemService.all().stream()
                .anyMatch(candidate -> candidate.title().equals(examCase.title()))) {
            throw fail(examCase, "该拒题里的《%s》其实在古诗库里——这题该答不该拒，考卷先修".formatted(
                    examCase.title()));
        }
    }

    private TreeSet<Integer> lessonsOf(String hanzi) {
        return new TreeSet<>(hanziService.findByHanzi(hanzi).stream()
                .map(entry -> entry.lessonNo())
                .toList());
    }

    private TreeSet<String> charsOf(int lessonNo) {
        return new TreeSet<>(hanziService.findByLesson(lessonNo).stream()
                .map(entry -> entry.hanzi())
                .toList());
    }

    private void require(boolean condition, EvalCase examCase, String message) {
        if (!condition) {
            throw fail(examCase, message);
        }
    }

    private IllegalStateException fail(EvalCase examCase, String message) {
        return new IllegalStateException("评测集对账失败 [%s]：%s".formatted(examCase.id(), message));
    }

    private String join(TreeSet<?> set) {
        return String.join("、", set.stream().map(String::valueOf).toList());
    }
}
