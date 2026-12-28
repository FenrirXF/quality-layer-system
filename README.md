# QualityMind · 智能需求分析与分层建议

从 FenrirXF/quality-layer-system 的 83ab923 独立升级。保留原需求管理、统计和系统管理。新增功能位于登录后的「智能分析」，路由 /insights。此版本用于本地演示。AI 部分为实习结束后的个人扩展。

## 用 Docker Compose 启动独立演示环境

需要 Docker Desktop、Compose v2 和首次下载依赖所需的网络。进入包含 compose.yaml 的文件夹，用 PowerShell 运行以下命令。

```powershell
$env:QM_DB_PASSWORD = [guid]::NewGuid().ToString("N")
"QM_DB_PASSWORD=$env:QM_DB_PASSWORD" | Set-Content -Encoding ascii -NoClobber .env
docker compose up --build -d
docker compose logs -f api
```

仅首次生成 .env。再次启动请打开新的 PowerShell，直接运行 docker compose up -d。若目录已有 .env，请保留原密码。浏览器打开 http://127.0.0.1:5173 ，原项目示例登录为 admin / admin123。容器内只连接独立的 MySQL 和 Redis，宿主机只发布前端回环端口。首次建库时自动导入示例。停止使用 docker compose down，数据卷保留。

本次环境没有 Docker，未实测容器启动。若已有自己的 MySQL 8、Redis、JDK 17 和 Node 22，可使用下方方式。

## 本地已有项目环境

**已有库无需迁移，不要在已有库上执行 quality_layer.sql。** 该文件仅供空白演示实例初始化。原脚本的删表命令已移除。使用自有数据库时先备份，用模拟数据演示。后端默认读取本机 3306 上的 quality_layer 和 6379 的 Redis，使用环境变量 SPRING_DATASOURCE_URL、SPRING_DATASOURCE_USERNAME、SPRING_DATASOURCE_PASSWORD、SPRING_DATA_REDIS_HOST、SPRING_DATA_REDIS_PASSWORD 覆盖设置。

1. 在 quality-layer-backend 目录运行 `./mvnw.cmd spring-boot:run`，服务端口 8081。
2. 在 quality_layer_frontend 目录运行 `npm ci`，再运行 `npm run dev`。打开 http://localhost:5173 。
3. 本地测试在后端目录运行 `./mvnw.cmd "-Dtest=QualityMindTest" test`。

## 五分钟演示

1. 选择「智能分析 → 需求统计」。输入“本周各区域需求量”，核对区域、起止日期和逾期数量，下载简报。再切换“上周各研发负责人需求量”。在新建演示库的初始化当天，本周应有 5 条，上周 1 条。
2. 选择「分层建议」。输入“学生首页公告增加分类和置顶展示”，查看相似度和原始编号。再输入一条无关的需求，确认会要求人工复核。
3. 在需求管理中新增一条同名但分层结论不同的需求，再次检索并观察冲突。建议只读，最终分层仍由原业务表单决定。
4. 模型开关默认关闭。配置后勾选「模型辅助」，尝试“帮我看看这个月按区域划分的需求情况”，核实界面显示的时间和维度。

## 模型连接

采用 Java 17 HttpClient 直接调用兼容 OpenAI Chat Completions 的接口，要求支持 tools 和指定函数 tool_choice。没有引入 Spring AI。后端启动前设置下列环境变量，Compose 用户可在 .env 中追加后运行 docker compose up -d api。

- QM_URL 为完整接口地址，含 /v1/chat/completions。容器访问本机模型可使用 http://host.docker.internal:端口/v1/chat/completions 。
- QM_MODEL 为服务端已部署的模型标识。
- QM_KEY 为可选 Bearer 密钥，仅在后端配置。远程服务使用 HTTPS。不要把 .env 提交到 Git。
- 开启模型后，发出的是用户输入，分层时还会发送候选标签和相似度。仅用可公开的演示数据。未配置时完全使用本地逻辑。外部接口异常时会提示错误，不会伪装为模型成功。

## 设计与限制

- GET /api/insights/options 获取区域和模型可用性。POST /api/insights/query 与 /api/insights/suggest 共用请求体 `{"text":"本周各区域需求量","ai":false,"region":""}`。登录要求沿用原项目。
- 本地查数支持本周、上周、本月、上月、本季度、今年、近30天、全部，搭配区域、技术经理、研发负责人、研发组长、测试组长、分层结论。区域值在页面下拉选择。模型仅返回受限参数，服务端验证后复用 MyBatis 统计。暂不支持任意 SQL、趋势预测或多期对比。
- 以创建时间筛选，起始日含当天，结束使用次日零点前。逾期以数据库当天为准，截止日已过且状态不是已完成。历史区间反映当前完成情况，并非历史快照。简报由规则和统计结果生成，图表为页面内条形图。
- 分层对最近 500 个有结论的案例做中文字符二元组 Dice 相似度检索。取分数至少 20 的前 3 条，分数为实验性阈值，不是模型置信度。缺证据、出现冲突或模型不认同时转人工。尚未做向量检索、人工标注效果基准或真实业务评估。
- 导入为同步整文件事务，每 500 行生成一条多值 INSERT。批次失败抛出异常回滚。大文件仍需要考虑请求超时、长事务和上传大小限制。统计缓存用随机版本隔离，提交后更新版本，旧值等 TTL 回收。失效失败会记录日志，可能短暂读到旧统计。
- 已修复按日期及多筛选项查询时的 SQL 拼接，并改为时间范围条件。实际索引收益、延迟和吞吐量需在具体 MySQL 数据集上验证。

## 本次验证记录

Java 17、Spring Boot 4.0.6。Maven test-compile、Spring Boot 隔离启动、直接运行 QualityMindTest.main 通过。用 MyBatis 生成 SQL、真实 XLSX 文件及模拟 Mapper 验证 1001 行按 500/500/1 拆分。覆盖 48 种句式组合、日期边界、分层冲突、空案例、模拟 HTTP 模型及非法参数。Maven Surefire 本机离线依赖不全。前端使用临时 Vite 配置禁用 esbuild 子进程并替代环境常量处理，2102 个模块打包通过。常规 npm run build、真实数据库与 Redis 的端到端验证、真实模型调用、容器联调及性能测试仍待完成。请勿把模拟验证写成生产性能指标。
