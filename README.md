# Ooder SDK 5.0.0

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)
[![Java](https://img.shields.io/badge/Java-25-green.svg)](https://openjdk.org/)
[![Maven](https://img.shields.io/badge/Maven-3.9+-blue.svg)](https://maven.apache.org/)

Ooder Agent 平台软件开发工具包，包含 Agent SDK、场景引擎、SPI 契约、六个场景适配器与平台公共库。

## 5.0 变化

- 统一版本：本期纳入的模块全部为 `5.0.0`。
- 拆开引擎：`scene-engine` 与 `scene-spi`、`scene-bpm-contract`、六个 `scene-adapter-*` 分开。
- 冻结协议：北向控制面 / 南向数据面口径保持不变，SPI 契约只增不改。
- 基线升级：JDK 25 + Spring Boot 3.5.3。

## 项目结构

```
ooder-sdk/
├── agent-sdk/                  # Agent SDK
│   ├── agent-sdk-core/
│   ├── agent-sdk-cli/
│   ├── agent-sdk-cli-starter/
│   ├── agent-sdk-spring-boot-starter/
│   ├── skills-framework/
│   ├── llm-sdk/
│   ├── context-spi/
│   └── skill-spi/
├── scene-spi/                  # 场景 SPI 契约
├── scene-bpm-contract/         # 场景与 BPM 稳定契约
├── scene-engine/               # 场景引擎
├── scene-adapter-vfs/          # VFS 适配器
├── scene-adapter-lucene/       # Lucene 适配器
├── scene-adapter-a2a/          # A2A 适配器
├── scene-adapter-org-msg/      # 组织消息适配器
├── scene-adapter-workflow/     # 流程适配器
├── scene-adapter-config-http/  # 配置 HTTP 适配器
├── ooder-annotation/           # 注解与 UI 元数据
├── ooder-common/               # 平台公共库
├── ooder-sc-sdk/               # 技能中心客户端 SDK
├── ooder-domain-spi/           # 领域契约
├── ooder-a2a/                  # A2A 协议运行时
├── ooder-lucene/               # 全文检索
├── ooder-api/                  # 基础 API
└── ooder-util/                 # 工具类
```

## 构建

要求：

- JDK 25
- Maven 3.9+

```bash
mvn -DskipTests clean install
mvn test
```

如需指向本地 Maven 仓储：

```bash
mvn -Dmaven.repo.local=/path/to/repository -DskipTests clean install
```

## 快速开始

在业务工程中引入 Agent SDK：

```xml
<dependency>
    <groupId>net.ooder</groupId>
    <artifactId>agent-sdk-core</artifactId>
    <version>5.0.0</version>
</dependency>
```

引入场景引擎：

```xml
<dependency>
    <groupId>net.ooder</groupId>
    <artifactId>scene-engine</artifactId>
    <version>5.0.0</version>
</dependency>
```

场景引擎通过适配器接入外部能力，接入新能力域时优先实现 `scene-spi` 契约与对应适配器，不修改引擎本体。

## 模块说明

| 模块 | 说明 |
|---|---|
| `agent-sdk` | Agent 生命周期、Story/Will 编排、技能框架、LLM SDK、CLI |
| `scene-engine` | 场景执行、路由、活动调度、上下文与事件 |
| `scene-spi` / `scene-bpm-contract` | 场景 SPI 与 BPM 稳定契约 |
| `scene-adapter-*` | VFS、Lucene、A2A、组织消息、工作流、配置 HTTP 适配 |
| `ooder-common` | 配置、数据库、公共客户端、VFS/组织/消息 Web 组件 |
| `ooder-sc-sdk` | 技能中心客户端（SPI / Client / Starter / Testkit） |
| `ooder-domain-spi` | 领域契约（示例域：finance / ledger / notify） |
| `ooder-a2a` | A2A 协议消息与路由 |
| `ooder-lucene` | 全文检索与索引 |

## 许可

MIT License。详见 [LICENSE](LICENSE)。

## 社区

- Gitee: https://gitee.com/ooderCN
- GitHub: https://github.com/oodercn
- 官网: https://ooder.cn
