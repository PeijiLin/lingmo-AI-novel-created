# DEF-09/10/15/07 修复证据（2026-12-15 深夜）

范围：2026-12-15 全流程测试报告的「文件与数据安全」簇四项（P2 DEF-09/10/15 + DEF-07）。

| 缺陷 | 修复 | 验证 |
|---|---|---|
| DEF-09 头像/封面不校验真实图片 | 新增 `utils/ImageGuard`：jpg/png 魔数 + ImageIO 解码 + 重编码落库（剥离 EXIF 等附加数据，PNG→JPG 抹平 alpha）；webp 做 RIFF/WEBP + VP8 分块容器校验（JDK 无 webp 编码器，不重编码，明示取舍）；`FileUtil` 新增 `upload(byte[], filename, contentType)` 字节上传 | `ImageGuardTest` 4 例（真图重编码、文本伪装拒、webp 容器、未知扩展拒）；`BookInfoServiceImplTest`/`UserAvatarAndDeletionTest` 夹具更新为真实图片字节 + 新增「文本改名 png 被拒」用例 |
| DEF-10 知识库上传不校验扩展名/MIME | 新增 `utils/KbUploadGuard`：最终扩展白名单（txt/md/pdf/doc/docx）+ 文件名任一点分段危险扩展拒绝（test.txt.exe / a.html.txt）+ 内容魔数（%PDF / PK / D0CF11E0）与文本嗅探（NUL 二进制拒绝、HTML 文档改名 txt 拒） | `KbUploadGuardTest` 3 例；`CustomizeKnowledgeBaseUploadTest` mock 补双流（守卫与 Tika 各读一次）后全过 |
| DEF-15 纯文本字段不剥离 HTML 字符 | 新增 `utils/PlainTextGuard`：昵称/笔名/创作方向/章节标题（新建+改名）统一拒绝 `<>`，与书名既有策略同文案同口径 | `PlainTextGuardTest` 2 例（正常标点不误伤：引号、书名号） |
| DEF-07 待采纳朱批刷新丢失 | 朱批卡补 `key/bookId/chapterId`；`utils/pendingNotes.ts` 按「书:章」落 localStorage（每章 ≤10 条、单条 ≤100k 字、30 天过期、脏数据静默丢弃）；`useAiCreation.restoreNotes` 按 key 去重恢复；CreatorView 500ms 去抖落盘 + 切章恢复 + 卸载前冲刷；恢复的润色稿因选区失效走既有「附于章末」降级 | `pendingNotes.spec.ts` 4 例；`useAiCreation.spec.ts` +2 例（完成朱批带归属键、恢复去重）；注：浏览器级持久化，跨设备漫游留作后端落库增强 |

## 全量回归（本机实测）

后端（`D:\Javaweb\apache-maven-3.9.6\bin\mvn.cmd test`）：

```
[WARNING] Tests run: 1563, Failures: 0, Errors: 0, Skipped: 3
[INFO] BUILD SUCCESS
```

（基线 1554 → 1563；期间旧用例 7 处失败均为「假图片/假流夹具被新守卫正确拦截」，已按新契约更新夹具）

前端（`npm run test:unit -- --run` + `npm run type-check`）：

```
Test Files  96 passed (96)
     Tests  602 passed (602)
```

（基线 596 → 602；vue-tsc 零错误）

## 备注

- DEF-09 行为变化：此前已入库的"假图片"文件不受影响（只拦新上传）；webp 只验容器不重编码。
- DEF-10 行为变化：KB 上传不再接受 html/svg/exe/双扩展/改名文件；魔数不符直接 40000。
- DEF-07 行为变化：待采纳朱批会写入 localStorage（key 前缀 `novel_pending_notes:{bookId}:{chapterId}`），30 天后自动失效。
