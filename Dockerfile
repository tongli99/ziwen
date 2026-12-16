# 字问应用镜像：多阶段构建。两个 FROM——第一个造 jar，第二个只搬结果。
# 构建层的全套家当（JDK、Maven、源码、几百 MB 依赖树）都不会进入最终镜像。

# ---- 构建层：JDK 21 + Maven，产出可执行 jar ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# 先只拷 pom 下载依赖：依赖只跟 pom 走，跟业务代码无关。代码天天改、pom 很少动，
# 这一层命中缓存时，改代码重新构建不必再下载依赖
COPY pom.xml ./
RUN mvn -B -q dependency:go-offline

# 再拷源码打包。测试不在镜像里跑：评测与联调需要真实 key 和 Redis/Qdrant，
# 那是 CI 与本地环境的职责；镜像构建只验证"能编译能打包"
COPY src ./src
RUN mvn -B -DskipTests package && cp target/ziwen-*.jar app.jar

# ---- 运行层：只装 JRE（没有 javac、没有 Maven、没有源码）----
# JDK 在运行期唯一多出来的东西是编译器与诊断工具，生产用不上，删掉即瘦身
FROM eclipse-temurin:21-jre
WORKDIR /app

# curl 仅供 compose healthcheck 探 /health；装完清缓存，不留 apt 的账
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

COPY --from=build /build/app.jar app.jar

# 对话页面与应用端口
EXPOSE 8082

# SQLite 库文件默认生成在工作目录（/app），编排里用 AI_SQLITE_FILE 指到数据卷
ENTRYPOINT ["java", "-jar", "app.jar"]
