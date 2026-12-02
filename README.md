# Multi-Agent-Intelligent-Education-and-Teaching-Platform

Multi-Agent-Intelligent-Education-and-Teaching-Platform 面向自学者，支持课节辅导、资料问答、课后练习和错题复习。**动态出题采用 RAG（检索增强生成）**，从相关学习资料检索原文，再生成带出处的练习。

[在线项目展示](https://johnmessi44539-crypto.github.io/Multi-Agent-Intelligent-Education-and-Teaching-Platform/) · [本地启动](#快速开始)

## 功能

- 辅导支持讲解、分步提示和复习。分层路由识别学习意图，短追问可沿用上一轮的教学模式。
- 练习记录按工作区保存。可以按近 30 天或上周筛选错题，并回看原作答。
- 审题按题号退回需要修订的题，最多返工一轮。通过校验的测验保存执行步骤、各阶段耗时和模型返回的 Token 用量。

## 动态出题如何使用 RAG

- **资料出题**按用户给出的主题，检索当前工作区的学习资料。选定某份资料时，检索范围限定在该资料内。
- **错题复习**由诊断 Agent 从近期错题中选出复习重点，再检索该知识点对应的课内资料。

LangGraph 在出题前通过 FastMCP 调用 BM25。命中的原文片段用于组题和审题，每题保留资料 ID、段号和原文，Spring Boot 在保存前校验引用。[出题工作流](learning-engine/study_engine/reviewed_quiz.py) · [BM25 检索工具](learning-engine/study_engine/mcp_tools.py)

## 项目结构

- [`backend/`](backend/) 是 Spring Boot 服务，处理课程、学习记录、辅导和测验。
- [`learning-engine/`](learning-engine/) 是 FastAPI 学习引擎，包含 LangGraph 工作流和 FastMCP 检索服务。
- [`frontend/`](frontend/) 是 Vue 3 学习工作台。

## 快速开始

准备 JDK 21 或更新版本、Maven 3.9+，以及 Node.js 20.19+ 或 22.12+。在仓库根目录打开两个终端。

```sh
cd backend
mvn spring-boot:run
```

```sh
cd frontend
npm ci
npm run dev
```

打开 [学习工作台](http://127.0.0.1:5173/)，可以试用内置课程、演示辅导和课后练习。Java 的默认端口是 `8080`，学习记录保存在 `backend/data/education/`。

## 启动资料出题

在 `learning-engine/` 中使用 Python 3.12 创建虚拟环境，并安装依赖。

```sh
python -m venv .venv
```

PowerShell 中用 `.\.venv\Scripts\Activate.ps1` 激活，macOS 或 Linux 中用 `source .venv/bin/activate` 激活。

```sh
python -m pip install -r requirements.txt
```

在两个已激活虚拟环境的终端中，从 `learning-engine/` 分别运行 MCP 和学习引擎。

```sh
python -m study_engine.mcp_tools
```

```sh
python -m uvicorn study_engine.api:app --host 127.0.0.1 --port 8090
```

进入「学习资料」添加几段事实性陈述，然后在「资料出题」选中这份资料。规则出题直接根据检索命中的原句生成题目。MCP 默认监听 `8091`，学习引擎默认监听 `8090`。

## 使用 DeepSeek 出题和审题

在启动学习引擎前，设置以下变量。引擎通过 DeepSeek 的 Responses API 发送本轮 JSON Schema，并用 Pydantic 检查候选号、题号和审题结果。 [DeepSeek Responses API](https://api-docs.deepseek.com/api/create-response/)

```powershell
$env:EDUCATION_QUIZ_LLM_BASE_URL = 'https://api.deepseek.com'
$env:EDUCATION_QUIZ_LLM_MODEL = 'deepseek-flash'
$env:EDUCATION_QUIZ_LLM_API = 'responses'
$env:EDUCATION_QUIZ_LLM_OUTPUT = 'json_schema'
$educationCredential = Read-Host 'DeepSeek API 密钥' -AsSecureString
$env:EDUCATION_QUIZ_LLM_API_KEY = [System.Net.NetworkCredential]::new('', $educationCredential).Password
python -m uvicorn study_engine.api:app --host 127.0.0.1 --port 8090
```

在「资料出题」选择「双 Agent 审题」。在 Java 基础课提交一次包含错题的练习后，可以从「学习进度」进入「根据错题出题」，查看诊断、题目出处和原作答。

也可将学习引擎连接到支持 OpenAI Chat Completions 的本地模型。把 `EDUCATION_QUIZ_LLM_API` 设为 `chat_completions`，填写运行地址和模型 ID。服务支持 JSON Schema 时可继续启用 `EDUCATION_QUIZ_LLM_OUTPUT=json_schema`。

普通辅导默认使用本地演示回复。启用 Java 侧的 DeepSeek 辅导时，在 Java 进程设置 `EDUCATION_MODEL_ENABLED=true` 和 `DEEPSEEK_API_KEY`。使用远程模型时，模型会收到回答或出题所需的资料片段。服务默认绑定本机，工作区 UUID 用于区分本地记录。

## 验证

- 在 `backend/` 运行 `mvn test`。
- 在 `learning-engine/` 运行 `python -m unittest discover -s tests`。
- 在 `frontend/` 运行 `npm run build`。

## 许可证

本仓库的教育助手源码使用 [MIT 许可证](LICENSE)。出题、审题和定向修订的流程参考了 [Lumen](https://github.com/ahmedEid1/lumen)。
