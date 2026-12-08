# 码境云图

面向开发者的 AI 编程助手，为用户提供**代码理解**与**开发辅助**服务。

- 支持**多轮对话**与**记忆持久化**
- 支持**RAG 知识库检索**，让回答基于自有文档
- 基于 **ReAct 模式**自主思考并调用**文件、终端及外部工具**执行多步骤任务
- 任务执行过程通过 **SSE 实时返回回答与执行进度**

## 技术栈

| 分类 | 选型 |
| --- | --- |
| 语言 / 构建 | Java 21、Maven、Spring Boot 3.5.16 |
| AI 框架 | Spring AI 1.1.x、Spring AI Alibaba 1.1.2.0 |
| 对话模型 | 阿里云百炼 DashScope（`qwen-flash`）、Ollama（`gpt-oss:20b`） |
| 向量模型 | DashScope `text-embedding-v4`（1536 维） |
| 向量存储 | PostgreSQL + pgvector（HNSW / COSINE_DISTANCE）、SimpleVectorStore（内存） |
| 流式输出 | Spring MVC `SseEmitter`、Reactor `Flux`、`ServerSentEvent` |
| 记忆持久化 | `MessageWindowChatMemory`（内存）、Kryo 序列化落盘的 `FileBasedChatMemory` |
| 文档处理 | Spring AI Markdown Reader、Apache POI（Word/Excel）、iText（PDF）、jsoup + Selenium（网页） |
| 前端 | Vue 3.5 + TypeScript + Vite、vue-router、axios、marked + DOMPurify + highlight.js |
| 其他 | MCP Client / Server（stdio、SSE）、JavaMail、Hutool、Lombok、Knife4j（OpenAPI 文档） |

## 核心能力

### 1. 多轮对话与记忆

- `ChatClient` + `MessageChatMemoryAdvisor`，通过 `chatId`（会话 ID）隔离多轮上下文，默认保留最近 10 条消息。
- 提供两种记忆实现：
  - 内存版 `MessageWindowChatMemory`（默认启用）；
  - 文件版 `FileBasedChatMemory`，使用 Kryo 序列化把每个会话写入本地文件，重启后记忆不丢失。
- Advisor 链路可插拔：`MyLoggerAdvisor`（日志）、`BannedWordsAdvisor`（违禁词校验）、`ReReadingAdvisor`（重读增强）。

### 2. RAG 知识库检索

- 文档加载：`LoveAppDocumentLoader` 读取 `classpath:document/*.md`，按 Markdown 水平分割线切片，并写入 `filename`、`status` 等元数据。
- 文档增强：`KeywordMetadataEnricher` 为每个切片生成关键词元数据（关键词增强）；另有 `MyTokenTextSplitter` 自定义分词切片示例。
- 向量存储两种方案：
  - `SimpleVectorStore`（内存，启动即加载，适合开发调试）；
  - `PgVectorStore`（PostgreSQL + pgvector，持久化，支持 HNSW 索引与余弦距离）。
- 检索增强：
  - `QuestionAnswerAdvisor`：向量检索 + 上下文拼接；
  - `LoveAppRagCustomAdvisorFactory` + `LoveAppContextualQueryAugmenterFactory`：按状态过滤文档的自定义检索增强；
  - `QueryRewriter`：基于 `RewriteQueryTransformer` 的查询重写；
  - `MultiQueryExpanderDemo`：多查询扩展示例；
  - `loveAppRagCloudAdvisor`：直连阿里云百炼云端知识库（`DashScopeDocumentRetriever`）。

### 3. ReAct 智能体与工具调用

执行链路：`BaseAgent` → `ReActAgent` → `ToolCallAgent` → `CodeManus`

- `BaseAgent`：智能体基类，维护状态机（`IDLE / RUNNING / FINISHED / ERROR`）、消息列表、最大步数（默认 20）、SSE 流式执行（`runWithSse`）、手动停止（`cancel`）与资源清理；内置**循环检测**，当模型连续输出重复内容时注入随机噪声提示词，引导其换策略。
- `ReActAgent`：把一步拆成「思考 `think()` + 行动 `act()`」。
- `ToolCallAgent`：由 Spring AI `ToolCallingManager` 真正执行工具调用，把工具结果回流给模型；调用 `terminate` 工具即结束任务，并带有「连续多轮无工具调用则自动收尾」的兜底机制。
- `CodeManus`：可直接使用的通用智能体实现（系统提示词 / 下一步提示词 / 最大步数均在此配置，可切换 Ollama 或 DashScope 作为底层模型）。

### 4. 内置工具（供模型自主调用）

| 工具 | 能力 |
| --- | --- |
| `FileOperationTool` | 读写文件（限定在 `tmp` 目录下） |
| `FileParseTool` | 解析 Word / Excel / CSV / PDF 文件文本 |
| `TerminalOperationTool` | 执行终端命令 |
| `WebSearchTool` | 联网搜索（百度搜索 API） |
| `WebScrapingTool` | 抓取网页正文，支持 JS 渲染页面（Selenium 无头浏览器） |
| `ResourceDownloadTool` | 按 URL 下载资源到本地 |
| `PDFGenerationTool` | 生成 PDF（支持中文） |
| `EmailTool` | 发送邮件 |
| `TimeTool` | 获取系统当前时间 |
| `TerminateTool` | 结束当前任务交互 |

所有工具在 `ToolRegistration#allTools()` 中统一注册为 `ToolCallback[]`，可整体注入使用。

### 5. MCP 扩展

通过 Spring AI MCP Client 接入外部 MCP Server（本地进程走 stdio、远程服务走 SSE），无需改代码即可扩展能力，例如内置示例中的百度地图、天气查询服务。项目同时提供了自研的 `weather-search-mcp` 服务作为自定义 MCP Server 示例。

## 快速开始

### 环境要求

- JDK 21、Maven 3.9+
- PostgreSQL 14+ 并安装 `vector` 扩展（pgvector）
- Ollama（可选，本地运行于 `http://localhost:11434`，需提前 `ollama pull gpt-oss:20b`）
- Node.js 22.18+ / npx（前端工程运行、以及启动基于 npx 的 MCP Server）
- 阿里云百炼 DashScope API Key（对话 + 向量化）、百度搜索 API Key（联网搜索工具）

### 1. 准备数据库

```sql
CREATE EXTENSION IF NOT EXISTS vector;
```

`vector_store` 表由 `PgVectorStore` 的 `initializeSchema(true)` 自动创建（`embedding vector(1536)`，HNSW + 余弦距离索引），无需手工建表。

> 注意：向量的维度必须与向量模型输出一致，当前配置为 **1536**，对应模型 `text-embedding-v4`（`text-embedding-v3` 仅支持 1024/768/512）。

### 2. 填写配置

`src/main/resources/application.yaml` 为通用配置，敏感信息放在激活的 `application-local.yaml`（`spring.profiles.active=local`）：

```yaml
ai:
  dashscope:
    api-key: your-dashscope-api-key   # 阿里云百炼 API Key
datasource:
  url: jdbc:postgresql://<host>:<port>/<database>
  username: your-db-username
  password: your-db-password
search-api:
  apiKey: your-baidu-search-api-key
mail:
  username: your-mail-account
  password: your-mail-auth-code
```

> 建议把真实密钥放在本地未纳入版本管理的文件中，不要提交到仓库。

### 3. 启动

```bash
# 开发模式
mvn spring-boot:run

# 打包运行
mvn clean package -DskipTests
java -jar target/agent-program-0.0.1-SNAPSHOT.jar
```

启动后服务地址为 `http://localhost:8080/api`（端口 8080，上下文路径 `/api`）。启动阶段会自动加载 Markdown 文档并写入向量库。

接口文档（Knife4j）：`http://localhost:8080/api/doc.html`

### 4. 跑测试

```bash
mvn test
```

## 接口一览

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/health` | 健康检查 |
| GET | `/api/ai/love_app/chat/sync` | 同步对话，返回完整回答 |
| GET | `/api/ai/love_app/chat/stream` | 流式对话，返回 `Flux<String>` |
| GET | `/api/ai/love_app/chat/sse` | 流式对话，返回 `ServerSentEvent` |
| GET | `/api/ai/love_app/chat/emitter` | 流式对话，返回 `SseEmitter` |
| GET | `/api/ai/chat/manus` | ReAct 智能体多步骤执行，SSE 实时推送每一步结果与思考过程 |
| POST | `/api/ai/chat/stop` | 按 `streamId` 停止正在输出的回答 |

通用参数：`message`（用户输入）、`chatId`（会话 ID，用于多轮记忆）、`streamId`（流标识，用于停止输出）。

示例：让智能体自主调用工具完成一个多步骤任务

```bash
curl -N --get "http://localhost:8080/api/ai/chat/manus" \
  --data-urlencode "message=帮我搜索 Spring AI 的最新特性，并把要点整理成 PDF 文件" \
  --data-urlencode "streamId=demo-1"
```

停止输出：

```bash
curl -X POST "http://localhost:8080/api/ai/chat/stop?streamId=demo-1"
```

## 项目结构

```
src/main/java/com/xia/agentprogram
├── agent                     # 智能体
│   ├── BaseAgent             # 基类：状态机、步数控制、循环检测、SSE 执行、停止与清理
│   ├── ReActAgent            # 思考 + 行动两步式智能体
│   ├── ToolCallAgent         # 工具调用型智能体（工具执行、terminate 终止、兜底收尾）
│   ├── CodeManus             # 通用编程助手智能体实现
│   └── model/AgentState      # 智能体状态枚举
├── app/LoveApp               # 对话服务：多轮对话、RAG、工具调用、MCP 等多种问答方式
├── advisor                   # 自定义 Advisor：日志、违禁词、重读增强
├── chatMemory                # FileBasedChatMemory：Kryo 落盘记忆
├── controller                # AIController（对话/智能体/停止接口）、HealthController
├── rag                       # RAG 相关：文档加载、向量存储、查询重写与检索增强
├── stream/SseStreamManager   # 流式会话注册与中断管理
├── tools                     # 10 个内置工具 + ToolRegistration 统一注册
├── result/Result             # 统一响应结构
├── constant/FileConstant     # 文件保存目录（项目根目录下 tmp）
└── demo/invoke               # 各类模型调用方式示例（HTTP / SDK / Spring AI / LangChain4j / Ollama）

src/main/resources
├── application.yaml          # 主配置（含模型、向量库、MCP、邮件等）
├── application-local.yaml    # 本地敏感配置（API Key、数据库账号）
├── mcp-servers.json          # MCP Server 列表（stdio）
└── document/*.md             # RAG 知识库语料

agent-program-frontend        # 前端工程（Vue 3 + TypeScript + Vite）
weather-search-mcp            # 自定义 MCP 服务（Spring AI MCP Server，stdio）
```

## 前端工程（agent-program-frontend）

- **技术栈**：Vue 3.5 + TypeScript + Vite，路由使用 vue-router（`/code-master` AI 编程大师、`/super-agent` AI 超级智能体），HTTP 使用 axios。
- **Markdown 渲染**：`marked` 解析 + `DOMPurify` 清洗 + `highlight.js` 按需注册 21 种语言高亮，代码块带语言标签与一键复制按钮。
- **流式通信**：未使用原生 `EventSource`，而是基于 `fetch + ReadableStream` 自研 SSE 解析。原因是后端 `SseEmitter` 写出的数据行为 `data:xxx`，而 `EventSource` 会按规范吞掉 `data:` 后的一个空格，导致模型逐 token 返回的缩进、空格丢失；自研解析保留原始字符，并通过 `POST /chat/stop` 支持中途停止（默认超时 180s，智能体页面 300s）。
- **本地开发**：`npm install && npm run dev`，开发端口 `5173`，`/api` 由 Vite 代理到后端 `http://localhost`。

## 自定义 MCP 服务（weather-search-mcp）

- 一个基于 Spring Boot 3.5.16 + Spring AI 1.1.8（`spring-ai-starter-mcp-server-webmvc`）的独立 MCP Server，演示如何把自研能力通过 MCP 协议暴露给主项目。
- 通过 `@Tool(name = "WeatherSearchTool", ...)` 注解声明天气查询工具，并在启动类中用 `MethodToolCallbackProvider` 注册为 `ToolCallbackProvider`。
- **支持 stdio 与 SSE 两种接入模式**，通过 `application.yaml` 中的 `spring.profiles.active` 切换（对应 `application-stdio.yaml` / `application-sse.yaml`，二者核心差异是 `stdio` 开关与是否以 Web 方式运行）：
  - **stdio 模式**（`stdio: true`，`web-application-type: none`）：作为子进程由主项目经 `mcp-servers.json` 拉起，无需额外端口；
  - **SSE 模式**（`stdio: false`，当前启用）：以 Web 服务方式独立运行（端口 `8127`），主项目通过 `spring.ai.mcp.client.sse.connections` 配置的 URL 连接。
- 打包为可执行 fat jar 后即可按所选模式运行（stdio 模式依赖 fat jar，否则 `java -jar` 会报「没有主清单属性」）。

## 关键实现说明

- **为什么手动声明 `PgVectorStore` Bean**：项目同时引入了 Ollama 与 DashScope，容器中存在多个 `EmbeddingModel` 候选，使用官方 starter 会因注入歧义启动失败，因此在 `PgVectorVectorStoreConfig` 中显式指定 `dashscopeEmbeddingModel` 并完成建表与数据导入。
- **DashScope 向量化分批**：其向量化接口单次请求最多 10 条文本，而 `PgVectorStore` 默认按 token 数分组，容易超出限制并返回 `400 InvalidParameter`。因此在构建时传入自定义 `BatchingStrategy`，固定每 10 条一批。
- **维度一致性**：`vector_store.embedding` 为 `vector(1536)`，向量模型必须输出 1536 维，故选用 `text-embedding-v4` 并在配置中显式指定 `dimensions: 1536`。
- **执行进度可视化**：智能体的每一步都会向 SSE 通道推送「Step N: 结果」与「思考结果」，前端可据此实时展示任务进度；任务可随时通过 `/chat/stop` 中断。
