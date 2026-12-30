# syntax=docker/dockerfile:1
# ============ 构建阶段：零第三方依赖，直接用 JDK 编译 ============
FROM eclipse-temurin:17-jdk AS build
WORKDIR /build
COPY src/main/java ./src/main/java
RUN find src/main/java -name '*.java' > sources.txt \
    && javac -encoding UTF-8 --release 17 -d classes @sources.txt

# ============ 运行阶段：仅保留 JRE 与运行所需资源 ============
FROM eclipse-temurin:17-jre
WORKDIR /app
ENV LANG=C.UTF-8 \
    TZ=Asia/Shanghai \
    PORT=8080 \
    QA_DEMO_SEED=true

COPY --from=build /build/classes ./classes
# config/llm.properties 不进入镜像（见 .dockerignore），模型密钥由 DEEPSEEK_API_KEY 注入
COPY config ./config
RUN mkdir -p logs

EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/${PORT:-8080}; printf "GET /api/health HTTP/1.0\r\n\r\n" >&3; head -1 <&3 | grep -q "200"'

# PORT 由云平台注入；ADMIN_KEY / DEEPSEEK_API_KEY 通过环境变量传入
ENTRYPOINT ["sh", "-c", "exec java -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai -Dqa.demo.seed=${QA_DEMO_SEED:-true} -cp classes com.campuswall.qa.QaApplication"]
