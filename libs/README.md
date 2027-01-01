# 本地依赖说明（`libs/`）

这里放置编译好的 `ShitBotUltra-MC-API` JAR，构建时由根 `pom.xml` 通过 `systemPath` 直接引用，不用等待公共 Maven 仓库。当前文件为 `ultra-minecraft-api-0.2.0-SNAPSHOT.jar`。

更新步骤：

1. 在 `../ShitBotUltra-MC-API` 执行 `mvn -B -ntp clean verify`。
2. 把 `../ShitBotUltra-MC-API/target/ultra-minecraft-api-<版本>.jar` 复制覆盖到这里。
3. 版本号变化时，同步修改根 `pom.xml` 的 `<mc-api.version>`。
4. 回到本目录执行 `mvn -B -ntp verify`。

不要只放这个 JAR 而删掉根 `pom.xml` / `common/pom.xml` 里的 `gson` 依赖；目前 `MC-API` 仅依赖 `gson`（WebSocket 和 YAML 为纯 Java 实现），Shade 打包时仍需一起打入并重定位 `gson`。
