# 字问（Ziwen）· 伴读小伙伴

> 问一个字，问一首诗，陪娃学习。

陪娃写作业的 AI 伴读——"字问先生"像爸妈一样耐心。

这是 **LangChain4j 中文入门教程系列的配套项目**：一篇教程 = 一个产品能力 = 一个 git tag，`git checkout` 对应版本即可跟着写。当前版本 **v0.8**。

## 当前版本能做什么（v0.8）

| 能力 | 说明                                                                                                  |
|---|-----------------------------------------------------------------------------------------------------|
| 有人设 | "字问先生"：耐心、讲解知识                                                                                      |
| 有记性 | 多轮对话记得上下文（滑动窗口）                                                                                     |
| 会流式 | 回答逐 token 流式输出                                                                                      |
| 不失忆 | 记忆落 Redis：重启服务对话还接得上，7 天不聊自动过期                                                                      |
| 会背诗 | 古诗 RAG：问"二年级写瀑布的诗"给全诗 + 题目作者 + 哪课学的                                                                 |
| 不重算 | 向量落 Qdrant：古诗向量化一次就存住，重启不用重算，启动更快、不花重复的钱                                                            |
| 有分寸 | Agentic RAG：模型自己决定查不查古诗书——闲聊直接答不翻书，问诗翻书并带出处                                                         |
| 不硬编 | 拒答有阈值兜底：相似度低于 ai.rag.min-score 的命中直接丢，书里没有的诗老实说"没有"，不拿最像的一首顶上                                       |
| 有刹车 | 工具循环护栏：单轮调用超过 ai.tool.max-calls-per-turn 次回劝停文本，模型拿已查到的结果收尾而不是报错；框架保险丝同步收紧（100 圈 → 10 圈）            |
| 不干等 | 工具执行的白屏期有动静：SSE 具名 status 事件推"字问先生正在翻古诗书…"，首个 token 一到自动撤掉                                          |
| 懂生字 | 生字表结构化查询：问"灌字哪课学的"秒答第几课第几页，要"第 2 课预习字表"按课列出——向量答不了的精确事实，走 SQLite 白名单查询                              |
| 分得清 | 多用户隔离：家长账号下挂娃、娃名下再挂多个聊天窗口，记忆键是"家长:娃:窗口"三段——同娃多窗口、老大老二、跨家庭各聊各的，请求参数冒充不出别家的键                          |
| 会分诊 | 多 Agent 路由：每轮先分诊再分发——背诗问背诗分身（只挂古诗工具）、查字问查字分身（只挂生字表工具），其余落回全能兜底；误分诊与分诊调用失败都落兜底，不放大成整轮失败；代价是每轮多一次分诊调用 |
| 会听写 | 两种开场：按课听字（生字表）、粘贴词表或拍词表照片自动识别；视觉是可选能力，没配照样手输开考；                                                     |
| 不断场 | 听写状态机落 Redis：页面倒计时到点自动报词，屏幕显示当前词的拼音（答案报完才全量放出）；刷新页面、重启服务都继续；半场听写不许被新开场悄悄覆盖                          |
| 会报词 | AI 开口报词（TTS）：每个词报两遍，停顿按每词间隔算好拼进一条 wav，读音放完自动推下一个；语音没配或中途失败，退回拼音 + 倒计时，听写照样走完 |
| 会判分 | 拍答卷自动判分：写完连拍几张交卷（上限 4 张），视觉模型逐格认字、代码精确比对，每词当场判对/错/存疑，成绩立出；认不出的宁标存疑不硬猜，照片用完即弃不落盘 |
| 能改判 | 家长改判双轨记录：不服的词点两下改判，家长结论独立成列、机器原判不改写永远留档；视觉没配或挂掉全部标存疑，听写照样判完 |
| 会记账 | 错词本：判错那一刻自动入册，记错了多少次、最近什么时候错的；在册的判对即出本，"已掌握"留给家长手动移出；改判跟着重结算，同一个结论反复点只记一笔 |
| 能重听 | 错词本勾几个重听几个；听写记录一场一条词快照，翻到哪天照原样再开一场；两种重听都拼成一份家长词表走 start-custom，不开新口子 |
| 会考试 | 20 条客观题考卷考自家 AI：生字→课、按课列字、古诗出处、该拒的负样本；开考先对账（答案与生字表/古诗库逐题核对，抄错答案拒绝开考），判卷全靠代码抽凭据精确比对（不请第二个 LLM 当裁判） |
| 有分数 | 端到端正确率、幻觉率、引用命中率、拒答恰当率四个指标从一张小混淆矩阵读出；每题独立会话防串题、跑批温度 0；报告 JSON 落盘，改一版 prompt 重跑一遍，涨跌当场可见——回归测试的最小闭环 |
| 能自部署 | 一键起全栈：clone、填 key、`docker compose --profile full up -d` 一条命令；多阶段构建的 JRE 镜像 + 依赖健康检查 + 三块数据卷，别人 clone 下来就能给自家娃用 |

## 演进路线

| 版本 | 功能                                                           | 状态 |
|---|--------------------------------------------------------------|---|
| v0.1 | 人设聊天 + 多轮记忆 + SSE 流式                                         | ✅ |
| v0.1.1 | 对话记忆落 Redis（重启不失忆）                                           | ✅ |
| v0.2 | 古诗 RAG（embedding + 内存向量库 + 引用来源）                             | ✅ |
| v0.2.1 | 向量库落 Qdrant（重启不重嵌入）                                          | ✅ |
| v0.3 | Agentic RAG（@Tool、该查才查、拒答）                                   | ✅ |
| v0.3.1 | 拒答做硬（相似度阈值、工具入参防御、结构化日志）                                     | ✅ |
| v0.3.2 | 工具循环护栏（软闸限次、保险丝收紧、status 状态推送、记忆窗口放宽到 30 条）                  | ✅ |
| v0.4 | 生字表结构化查询（SQLite、只读白名单查询、"字→课"与"课→字表"两个工具）                    | ✅ |
| v0.5 | 多用户隔离 + 家长注册（记忆键 parentId:childId:windowId、多窗口、轻量认证、儿童信息最小化） | ✅ |
| v0.5.1 | 多 Agent 路由与任务分解（RouterAgent 分诊、背诗/查字专才、全工具兜底含分诊失败降级）         | ✅ |
| v0.6 | 听写（上）：视觉模型、词表照片 JSON 防御解析、听写状态机落 Redis             | ✅ |
| v0.6.1 | 听写（中）：TTS 报词（每词报两遍、停顿拼进 wav、语音没配拼音兜底） | ✅ |
| v0.6.2 | 听写（下）：拍照判分 + 家长改判（感知与判断分家、双轨记录、照片即传即弃） | ✅ |
| v0.6.3 | 听写（终）：错词本 + 听写记录（判错自动入册、判对出本、勾选重听、照词快照重听） | ✅ |
| v0.7 | 评测与幻觉量化（20 条考卷、开考对账、代码判卷、混淆矩阵 4 指标、回归报告、CI 无 key 体面跳过） | ✅ |
| v0.8 | 一键部署与开源发布（Docker 多阶段构建、compose 全栈 profile、健康端点、.env 模板） | ✅ 当前 |

## 快速开始

### 一键部署（v0.8 起）

环境要求只有 Docker；API Key 两把起步——chat、embedding 必配，视觉、语音可选（不配各走降级）。

```bash
git clone https://github.com/tongli99/ziwen.git && cd ziwen
cp .env.example .env    # 编辑 .env，填入自己的 key
docker compose --profile full up -d
```

三行起全栈：app（多阶段构建的 JRE 镜像）+ Redis + Qdrant，依赖健康后 app 才启动，三块数据全部落卷、重启不丢。首次启动自动建 SQLite 库并灌入生字表种子（只录了二年级上前 4 课，换自家课本在 src/main/resources/data.sql 补录），并把古诗库整本嵌入 Qdrant（走 embedding API，几秒到几十秒视网络）；之后重启日志显示"跳过嵌入"，不再重嵌。

打开 http://localhost:8082 ，先注册一个家长账号（用户名 + 密码），给娃建个档案（只要一个昵称），然后问一句试试：

```
你：二年级那首写瀑布的诗，背给我听？
AI：《望庐山瀑布》，李白写的，你们二年级上第 8 课学的——
    日照香炉生紫烟，遥看瀑布挂前川。飞流直下三千尺，疑是银河落九天。
你："灌"字是哪一课学的？
AI：第 2 课《我是什么》学的，在第 6 页——灌，guàn，20 画，三点水旁。
你：帮我背一下《将进酒》
AI：我的古诗书里还没有这首哦。
```

### 本地开发（跟教程写代码）

环境要求：JDK 21、Maven 3.9+、Docker。compose 不带 `--profile` 只起依赖，应用跑在 IDE / mvn 里直连 localhost：

```bash
# 1. 配置模型：变量清单同 .env.example，export 进 shell（chat 一家、embedding 一家，都是 OpenAI 兼容协议）
export AI_CHAT_BASE_URL=https://api.deepseek.com/v1
export AI_CHAT_API_KEY=sk-xxx
export AI_CHAT_MODEL=deepseek-v4-pro
export AI_EMBEDDING_BASE_URL=https://dashscope.aliyuncs.com/compatible-mode/v1
export AI_EMBEDDING_API_KEY=sk-xxx
export AI_EMBEDDING_MODEL=text-embedding-v3
# 视觉、语音同 .env.example 的可选段：不配各走降级，功能不缺

# 2. 起外部依赖：Redis（对话记忆、登录 token、听写状态）+ Qdrant（古诗向量库，v0.2.1 起）
docker compose up -d

# 3. 启动
mvn spring-boot:run
```

### 给 AI 出张考卷（v0.7 评测跑批）

上面的对话对不对，不靠"感觉"，靠考卷——20 条客观题（生字→课、按课列字、古诗出处、该拒的负样本）从命令行一键考完，输出四个指标与每题"期望 vs 实际"：

```bash
# 前置：key 已配（同上）、docker compose up -d 已起；评测走真实链路，温度自动关到 0
mvn test -Dtest=EvalSuiteTest
# 报告 JSON 落盘 target/eval/eval-<批次>.json，错例全文在里面

# 回归对比：改一版 prompt / 换模型后，拿旧报告当基线再跑一遍，四个指标的涨跌当场打印
EVAL_BASELINE=target/eval/eval-20260101-120000.json mvn test -Dtest=EvalSuiteTest
```

考卷在 `src/main/resources/eval/exam-v1.json`：题目与标准答案写在一张卷上，开考时逐题与生字表 / 古诗库对账，答案抄错或录错题直接拒绝开考；没有 key 的环境（比如读者的 CI）该测试自动跳过，不算失败。判卷是纯代码（抽"第 N 课"、《书名号》诗题、指定原句再精确比对），不请第二个 LLM 当裁判；规则接不住的答案归"判卷不明"，落盘供人工复核。

## 接口

v0.5 起除注册/登录/注销外全部要求登录：token 放在登录响应的 data 里，前端存 localStorage，
此后每个请求以 `Authorization: Bearer` 头带回，校验不过返回 401。

| 接口 | 说明 |
|---|---|
| `GET /` | 内置对话页面（未登录自动跳转独立登录页 login.html） |
| `POST /api/auth/register` | 家长注册，body：`{"username": "...", "password": "..."}`，成功即在响应里返回 token |
| `POST /api/auth/login` / `POST /api/auth/logout` | 登录 / 注销（注销即删 Redis 里的 token） |
| `GET /api/children` / `POST /api/children` | 列出 / 新建娃档案（娃只有昵称一个字段） |
| `GET /api/children/{childId}/windows` / `POST 同路径` | 列出 / 新开聊天窗口：一个娃可开多个，窗口间记忆互不串 |
| `DELETE /api/children/{childId}/windows/{windowId}` | 删除窗口：SQLite 删窗口行，连带清空其对话记忆 |
| `DELETE /api/children/{childId}` | 删除娃：SQLite 删档案与名下全部窗口，连带清空各窗口的对话记忆 |
| `POST /api/chat` | 同步问答，body：`{"windowId": 1, "question": "..."}`，记忆键由家长 id + 娃 id + 窗口 id 在服务端拼成 |
| `GET /api/chat/stream?windowId=...&question=...` | SSE 流式问答，逐 token 推送；工具执行期间另推具名 status 事件 |
| `DELETE /api/chat/memory/{windowId}` | 清空该窗口的对话记忆（从 Redis 删，窗口档案不动） |
| `GET /api/poems` | 古诗库全量列表 |
| `GET /api/poems/search?question=...` | 裸检索：不调 chat 模型，返回命中的古诗 + 相似度得分；低于 `ai.rag.min-score` 的命中被过滤，空结果即"书里没有" |
| `GET /api/dictation/lessons` | 听写可选的课：生字表里真录过的课 |
| `POST /api/dictation/wordlist-photo` | 拍词表照片认词（multipart 字段 `photo`，返回词 + 拼音）；识别结果进家长确认框 |
| `POST /api/dictation/{childId}/start` · `/start-custom` | 开一场听写：按课听字 / 家长词表；进行中的一场再开场会被拒 |
| `GET /api/dictation/{childId}` | 当前听写状态（打开听写页先问一句"报到哪了"） |
| `POST /api/dictation/{childId}/next` | 报下一个词；最后一个词报完，返回全量答案页 |
| `POST /api/dictation/{childId}/restart` | 重新听一遍：同一场、同一份词表，游标归零从头再报 |
| `DELETE /api/dictation/{childId}` | 结束这场：清掉状态回入口 |
| `GET /api/dictation/{childId}/audio?index=...&interval=...` | 报词读音：一条烘焙好停顿的完整 wav，每词报两遍（v0.6.1 新增；语音没配该口降级，页面退拼音 + 倒计时） |
| `POST /api/dictation/{childId}/submit` | 交卷判分：拍好的答卷照片传上来（multipart 多张 `photos`，上限 4），逐词当场判对/错/存疑；视觉没配或没传照片，全部标存疑照样出成绩 |
| `POST /api/dictation/{childId}/override` | 家长改判：body `{"wordIndex": 0, "verdict": "WRONG"}`，家长结论独立 parentVerdict 列，机器判不改写；verdict 不传即退回机器判 |
| `GET /api/dictation/{childId}/mistakes` | 错词本：一个娃一本，最近错的排最前，记错了多少次、最近什么时候错 |
| `DELETE /api/dictation/{childId}/mistakes/{hanzi}` | 移出错词本（"已掌握了"）；词在 URL 路径里，前端编码后传 |
| `GET /api/dictation/{childId}/logs` | 听写记录：一场一条词快照（连拼音），翻到哪天照原样重听 |

接口调试样例在 [http/](http/) 目录，VSCode 装 REST Client 扩展后，逐条点 Send Request 即可（登录响应脚本把 token 存进变量，同文件内后续请求自动带上）。

## 技术栈

Java 21 · Spring Boot 3.5 · LangChain4j 1.19 · Redis（对话记忆 + 登录 token + 听写状态） · Qdrant（古诗向量库） · SQLite（生字表 + 用户档案 + 错词本/听写记录） · 通义千问 embedding / 视觉（词表认词 + 答卷判分）/ 语音（视觉与语音可选） · Maven。

## 内容与隐私红线

开源的是代码，内容自己把关。这个项目的边界：

- 古诗只收录作者去世满 50 年的作品原文（题、作者、朝代、原文、年级课序），释义赏析由模型运行时生成、不落库；课文全文、课本注释、插图、朗读音频一律不入库
- 生字表（字 → 课 → 页）对着自家课本人工录入，不从任何 APP / 网站爬取
- 注册主体是家长，不收集儿童个人信息（娃档案只有一个昵称）
- 听写照片即传即弃：词表与答卷照片判完即弃、不落盘，娃的笔迹不留服务器
- 自部署定位：`docker compose --profile full` 一键起全栈，不承担运营责任

## License

MIT，详见 [LICENSE](LICENSE)。


