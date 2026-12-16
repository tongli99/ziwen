package com.tong.ziwen.ai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * 评测跑批入口：一次真实的全链路考——分诊、专才、工具、检索、Redis 记忆全真，
 * 所以只在配了真实 key 的环境里跑（没配的本地与读者 fork 自动跳过，CI 单测照常）。
 *
 * <p>跑法：{@code docker compose up -d} 后
 * {@code AI_CHAT_API_KEY=… AI_EMBEDDING_API_KEY=… mvn test -Dtest=EvalSuiteTest}。
 * 断言只盯"20 题都考完、没有运行失败"——分数本身不断言：评测是给作者看涨跌的，
 * 不是给 CI 卡阈值的，阈值一设就腐烂。回归对比用 EVAL_BASELINE 环境变量指一份
 * 旧报告 JSON，跑完把四个指标的涨跌打印出来，"改一版 prompt 提了几分"当场可见。</p>
 *
 * <p>温度通过 {@code ai.chat.temperature=0} 关掉随机性——与分诊
 * {@code router-temperature=0} 同一个道理：跑批要的是可复现，不是灵感。</p>
 */
@Slf4j
@SpringBootTest(properties = {"ai.chat.temperature=0.0"})
@EnabledIfEnvironmentVariable(named = "AI_CHAT_API_KEY", matches = ".+")
@EnabledIfEnvironmentVariable(named = "AI_EMBEDDING_API_KEY", matches = ".+")
class EvalSuiteTest {

    /** 真实考卷的题数：考卷加题删题时这个数要跟着改，考卷完整性也有个钉子。 */
    private static final int EXPECTED_CASE_COUNT = 20;

    @Autowired
    private EvalRunner evalRunner;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void examRunsEndToEndAndProducesReport() throws Exception {
        EvalReport report = evalRunner.run();

        assertThat(report.metrics().total())
                .as("评测集应是 %d 题，题数变了先改这个常量再改考卷", EXPECTED_CASE_COUNT)
                .isEqualTo(EXPECTED_CASE_COUNT);
        assertThat(report.metrics().runErrorCount())
                .as("有链路失败的题：报告里 outcome=RUN_ERROR 的行就是现场")
                .isZero();

        compareWithBaselineIfProvided(report);
    }

    /** 回归对比：EVAL_BASELINE 指向旧报告 JSON 时打印涨跌；不指就跳过，不打扰首次跑。 */
    private void compareWithBaselineIfProvided(EvalReport report) throws Exception {
        String baselinePath = System.getenv("EVAL_BASELINE");
        if (baselinePath == null || !Files.exists(Path.of(baselinePath))) {
            return;
        }
        EvalReport baseline = objectMapper.readValue(Path.of(baselinePath).toFile(), EvalReport.class);
        List<String> lines = report.compareTo(baseline);
        lines.forEach(log::info);
        assertThat(lines).isNotEmpty();
    }
}
