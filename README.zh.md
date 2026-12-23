# OpenBao Java SDK

[English](README.md) | [简体中文](README.zh.md)

面向 **Java 8+** 的同步 OpenBao / Vault KV 客户端。支持 KV v1 与 v2（读取、写入、列表、删除）、静态 Token、AppRole 登录，以及可选的 Namespace 请求头。

> 首个版本仍在开发中（`0.1.0-SNAPSHOT`）。在依赖它之前，请先在本地执行 `mvn install`。

## 安装

先构建并把快照安装到本地 Maven 仓库：

```sh
mvn install
```

然后声明依赖：

```xml
<dependency>
  <groupId>io.github.shalk</groupId>
  <artifactId>openbao-java-sdk</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

SDK 将 Apache HttpClient 5 Classic 和 minimal-json 声明为普通运行时依赖。`slf4j-api` 的 scope 为 `provided`；请在应用中添加一个 SLF4J binding 以采集 HTTP 客户端日志（否则 SLF4J 会回退到空实现）。

## 快速开始：使用 Token

```java
import io.github.shalk.openbao.KvClient;
import io.github.shalk.openbao.OpenBaoClient;
import java.net.URI;
import java.util.Collections;
import java.util.Map;

OpenBaoClient client = OpenBaoClient.builder(URI.create("https://bao.example.com"))
        .token(System.getenv("BAO_TOKEN"))
        .build();
KvClient kv = client.kvV2("secret"); // v1 挂载请使用 kvV1("secret")。
kv.write("app/config", Collections.singletonMap("enabled", true));
Map<String, Object> config = kv.read("app/config");
System.out.println(config.get("enabled"));
kv.list(""); // 列出挂载根目录；以 / 结尾的 key 表示目录
kv.delete("app/config"); // KV v2 仅软删除最新版本
```

传入的服务地址只包含 origin，不带路径。SDK 自身不会读取任何环境变量。`read` 返回不可变 Map，并保留 JSON 类型（数字使用 `BigDecimal`）。读取不存在的密钥或列表时可能返回 HTTP 404；`OpenBaoException` 会保留该状态码，而不是返回空结果。

## 使用 AppRole（可选 Namespace）

```java
import io.github.shalk.openbao.AppRoleLogin;

OpenBaoClient client = OpenBaoClient.builder(URI.create("https://bao.example.com"))
        .namespace("team-a") // 根命名空间可省略。
        .build();
AppRoleLogin login = client.auth().loginAppRole(roleId, secretId);
KvClient kv = client.withToken(login.getClientToken()).kvV2("secret");
```

自定义 AppRole 挂载路径请使用 `loginAppRole(mount, roleId, secretId)`。登录结果还包含租约时长（秒）和 `renewable` 标志。

## Token 续期

SDK 提供了三个 Token 续期接口。续期始终需要显式调用；SDK 不会自动定时或自动续期。每个方法都有可选的 `increment` 参数重载（时长字符串，例如 `"30s"` 或 `"1h"`）；服务端可能会忽略该续期时长。

```java
import io.github.shalk.openbao.TokenRenewal;

// 续期当前客户端配置的 Token（POST /v1/auth/token/renew-self）。
TokenRenewal renewed = client.withToken(login.getClientToken()).auth().renewSelf("1h");

// 按 Token ID 续期其他 Token（POST /v1/auth/token/renew）；
// 调用方 Token 需要具备 auth/token/renew 的 update 权限。
TokenRenewal byToken = client.auth().renew(otherToken, "1h");

// 按 Accessor 续期 Token（POST /v1/auth/token/renew-accessor）；
// 调用方 Token 需要具备 auth/token/renew-accessor 的 update 权限。
TokenRenewal byAccessor = client.auth().renewAccessor(accessor, "1h");
```

`TokenRenewal` 返回续期后的 Token 值（按 Accessor 续期时 `clientToken` 为空字符串）、新租约时长（秒）以及 `renewable` 标志。

## 配置

| Builder 选项 | 默认值 | 说明 |
| --- | --- | --- |
| `token(String)` | 无 | 通过 `X-Vault-Token` 发送的静态 Token |
| `namespace(String)` | 无 | 通过 `X-Vault-Namespace` 发送的 Namespace |
| `connectTimeoutMillis(int)` | `5000` | 连接超时（毫秒） |
| `readTimeoutMillis(int)` | `15000` | 读取超时（毫秒） |
| `sslContext(SSLContext)` | JVM 默认 | 仅对该客户端生效的自定义 TLS 信任根 |

客户端不可变，可跨线程复用。`withToken` 返回一个新客户端，沿用相同的服务地址、Namespace、超时与 TLS 配置。

## 错误处理

远程调用失败会抛出受检异常 `OpenBaoException`，其 `Kind` 取值如下：

- `HTTP` — 非 2xx 响应；`getStatusCode()` 返回 HTTP 状态码。
- `TRANSPORT` — 网络或 TLS 失败；状态码为 `-1`。
- `RESPONSE_FORMAT` — 响应体格式不符合预期或无法解析。

本地参数非法时抛出 `IllegalArgumentException`。异常信息中不包含 URL、凭据、服务端响应体或底层异常消息。

## 行为与限制

- SDK 不会自动续期 Token，也不会跟随 HTTP 重定向或主动重试。
- 请使用 HTTPS，并连接能够处理请求或透明转发的节点/网关；私有信任根可通过 `sslContext` 配置。
- 挂载路径与密钥路径均为相对路径，每个路径段独立按 UTF-8 编码。空内部路径段、`.`/`..` 段以及反斜杠会被拒绝。
- 不提供挂载发现，也不会推断 KV 版本；请显式指定挂载路径和版本。
- 传输层每次调用都会打开并关闭连接，不暴露连接池或关闭生命周期。
- 不在支持范围内：其他认证方式、HA 重定向、管理接口、CAS、历史版本读取、恢复（undelete）与永久销毁。

## 从 BetterCloud 迁移

将 `vault.logical().read("secret/app")` 替换为 `client.kvV1("secret").read("app")`（v2 挂载使用 `kvV2`）。请显式指定实际挂载路径和版本；SDK 没有默认版本，也不做挂载发现。HTTP 子集是兼容的，但它不是 BetterCloud 驱动的源码级或二进制级替代品。

## 本地验证

```sh
mvn clean package                 # HTTP 与 TLS 单元测试，无需 Docker
mvn spotless:apply                # 使用 google-java-format 格式化 Java 源码
./scripts/smoke-jar.sh            # 使用运行期依赖对打包后的 JAR 做冒烟测试
./scripts/test-integration.sh     # 需要 Docker Compose v2 与 curl
```

集成测试脚本会以随机回环端口和仅用于测试的 root token 启动/停止临时 dev 模式容器。切勿将 Compose 文件部署到生产环境。运行成功时每个服务会输出一行就绪日志及通过摘要；某一步失败时会输出诊断信息。测试套件验证的兼容性基线如下：

| 服务端 | 覆盖范围 |
| --- | --- |
| OpenBao 2.4.0 | 根命名空间的 KV v1/v2 与 AppRole；子命名空间的 AppRole 与 KV v2 隔离 |
| Vault Community 1.20.0 | 根命名空间的 KV v1/v2 与 AppRole |

这些固定版本仅作为测试基线，不构成部署建议。Vault Enterprise 的 Namespace 尚未验证。完整范围与失败行为见 [HTTP 契约](openapi.yaml) 和 [设计文档](DESIGN.md)。

## 许可证

基于 [Apache License 2.0](LICENSE) 授权。
