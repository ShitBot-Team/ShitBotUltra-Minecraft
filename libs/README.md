# Local MC-API JAR (`libs/`)

本目录用于直接放置编译好的 `ShitBotUltra-MC-API` JAR，Maven 构建会直接从这里导入 `ultra-minecraft-api-${mc-api.version}.jar` 并打包进 `ultra-minecraft-common` 与四个平台插件中：

- 当前文件：`ultra-minecraft-api-0.2.0-SNAPSHOT.jar`
- 更新方式：
  1. 在 `../ShitBotUltra-MC-API` 执行 `mvn -B -ntp clean verify`（或 `install`）。
  2. 将 `../ShitBotUltra-MC-API/target/ultra-minecraft-api-<version>.jar` 复制覆盖到此目录。
  3. 若版本号变化，同步修改根目录 `pom.xml` 中的 `<mc-api.version>`。
  4. 在本仓库执行 `mvn -B -ntp verify`。
- 注意：不要只放 `ultra-minecraft-api-*.jar` 而删掉根 `pom.xml` / `common/pom.xml` 中的 `gson` 显式依赖，否则 Shade 打包时会丢失运行依赖（WebSocket 与 YAML 均为纯 Java 零依赖实现）。
