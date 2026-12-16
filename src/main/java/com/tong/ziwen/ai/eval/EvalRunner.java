package com.tong.ziwen.ai.eval;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tong.ziwen.ai.config.AiProperties;
import com.tong.ziwen.ai.service.ChatDispatcher;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 评测跑批：把整张考卷过一遍真实链路：分诊、专才、工具、检索、存储。
 *
 * <p>打的是 Agent 层，不是 HTTP 层：直接调 {@link ChatDispatcher}，登录与 SSE 那层
 * 有各自的测试，塞进评测只会让错例难归因。
 * 每题新开一个会话 {@code eval:批次:用例}，因为系统带 Redis 记忆，共用会话 id 会让上一题的对话
 * 串进下一题的答案，出错例难归因。</p>
 *
 * <p>单题失败（超时、限流）不中断跑批：记为"运行失败"照样出分。
 *    跑两次再比对，"改一版 prompt 看几分涨跌"的回归闭环。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvalRunner {

    private static final DateTimeFormatter RUN_ID = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final EvalCaseLoader evalCaseLoader;
    private final ChatDispatcher chatDispatcher;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    /** 跑完整张考卷：逐题作答、判卷、汇总、落盘，返回报告对象。 */
    public EvalReport run() {
        String runId = LocalDateTime.now().format(RUN_ID);
        List<EvalCase> exam = evalCaseLoader.load();
        log.info("eval=run | runId={} | 题数={}", runId, exam.size());

        List<EvalReport.ResultRow> rows = new ArrayList<>();
        for (EvalCase examCase : exam) {
            // 每题独立会话：批次号带在 id 里，上一批的残留也进不来（7 天 TTL 自清理）
            String sessionId = "eval:%s:%s".formatted(runId, examCase.id());
            rows.add(answerAndJudge(runId, examCase, sessionId));
        }

        EvalReport report = new EvalReport(runId, LocalDateTime.now(),
                aiProperties.getChat().getModelName(),
                aiProperties.getChat().getTemperature(), rows);
        Path reportFile = writeReportFile(report);
        report.prettyLines().forEach(log::info);
        log.info("eval=done | runId={} | 报告已写入 {}", runId, reportFile.toAbsolutePath());
        return report;
    }

    /** 单题作答 + 判卷。链路异常不向上抛：记"运行失败"，跑批照常走完。 */
    private EvalReport.ResultRow answerAndJudge(String runId, EvalCase examCase, String sessionId) {
        long startedAt = System.currentTimeMillis();
        try {
            String answer = chatDispatcher.chat(sessionId, examCase.question());
            AnswerJudge.Judgement judgement = AnswerJudge.judge(examCase, answer);
            log.info("eval=case | runId={} | caseId={} | category={} | outcome={} | elapsedMs={}",
                    runId, examCase.id(), examCase.category(), judgement.outcome(),
                    System.currentTimeMillis() - startedAt);
            return new EvalReport.ResultRow(examCase, answer, judgement.outcome(), judgement.detail());
        } catch (RuntimeException e) {
            log.warn("eval=case | runId={} | caseId={} | outcome=RUN_ERROR | error={}",
                    runId, examCase.id(), e.getMessage());
            return new EvalReport.ResultRow(examCase, null, EvalOutcome.RUN_ERROR, e.getMessage());
        }
    }

    /** 报告落盘 JSON：答案全文都在里面，错例复盘不用重跑。写不进去只记日志 */
    private Path writeReportFile(EvalReport report) {
        Path reportFile = Path.of("target", "eval", "eval-%s.json".formatted(report.runId()));
        try {
            Files.createDirectories(reportFile.getParent());
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(reportFile.toFile(), report);
        } catch (IOException e) {
            log.warn("评测报告写入失败，分数以日志为准 | error={}", e.getMessage());
        }
        return reportFile;
    }
}
