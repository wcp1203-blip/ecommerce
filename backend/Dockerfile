# syntax=docker/dockerfile:1
#
# 後端的部署映像檔（#43）。在 backend/ 目錄下 build：
#   docker build -t ecommerce-backend .
#
# 分兩個階段（multi-stage build）：
#   1. build：用完整 JDK 編譯出 jar
#   2. runtime：只放 JRE 和 jar，映像檔比較小，也沒有編譯工具可被利用

# ───────────── 第 1 階段：編譯 ─────────────
FROM eclipse-temurin:25-jdk AS build
WORKDIR /workspace

# 先只複製「決定要下載哪些套件」的檔案。
# 只要 pom.xml 沒變，這一層的快取就能重用，不用每次重新下載套件。
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q dependency:go-offline

# 再複製程式碼並打包。
# 測試已經在 CI 用 Testcontainers 跑過了，而且 build 映像檔時沒有 Docker 可以開測試資料庫，所以這裡跳過測試。
COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q package -DskipTests \
 && cp target/*.jar app.jar

# ───────────── 第 2 階段：執行 ─────────────
FROM eclipse-temurin:25-jre

# 官方 base image 大約一兩週才重新發佈一次，期間 Ubuntu 修好的漏洞要自己補上，
# 不然 CI 的 Trivy 掃描（#109）會擋下來。只升級已安裝的套件，不加新套件。
RUN apt-get update \
 && apt-get upgrade -y --no-install-recommends \
 && rm -rf /var/lib/apt/lists/*

# Ubuntu 26.04 的 base image 內建 pebble（Canonical 的服務管理工具，Go 寫的），
# 我們的容器只跑 java，用不到它。它裡面的 Go 標準函式庫有已修補的 HIGH 漏洞，
# 會讓 Trivy 擋下來；與其等上游重新發佈，不如直接刪掉，少一支用不到的程式也少一點攻擊面。
# 第一行把檔案屬於哪個套件印在 build log，方便之後查。
RUN (dpkg -S /usr/bin/pebble || echo "/usr/bin/pebble: not owned by a package") \
 && rm -f /usr/bin/pebble

# 不要用 root 跑：就算程式被攻破，攻擊者也只有一般使用者的權限
RUN groupadd --system app && useradd --system --gid app --no-create-home app
WORKDIR /app
COPY --from=build --chown=app:app /workspace/app.jar app.jar
USER app

# JVM 預設最多只用容器記憶體的 25%，容器裡只有這一支程式，調高到 75%
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"

# 部署平台會用環境變數 PORT 告訴程式要聽哪個 port（見 application.properties），預設 8080
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
