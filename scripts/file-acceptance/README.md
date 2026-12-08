# F01 文件传输验收

在运行 V86 或后续兼容版本的隔离预发环境执行。使用具备上传及读取自身普通附件权限的验收账号，由环境注入 `CONCERTO_FILE_ACCEPTANCE_USER` 和 `CONCERTO_FILE_ACCEPTANCE_PASSWORD`。脚本会留下两个名称以 `f01-acceptance-` 开头的合成附件，使用可按环境规程清理的测试库和附件存储。

```bash
python3 scripts/file-acceptance/run.py --site "$staging_url" > f01-evidence.json
```

默认经指定入口以 2 MiB/s 上传 96 MiB，随后重试相同文件、下载并核对长度和 SHA-256。另上传一张 PNG，在收到成功状态后关闭连接并丢弃回执，再验证重试和下载媒体类型。同一标识提交变更内容时应返回 409。JSON 记录文件 ID、耗时、摘要及断开的回执重试结果。脚本默认接受 HTTPS 和本机回环 HTTP。验收仅提供 HTTP 的内网测试环境时，添加 `--allow-http` 并使用该环境的专用测试账号。需要快速冒烟时可传入 `--size-mib 1`，正式验收保留默认大小和速率。

归档预览与下载、活动材料重试、推文长图取消与重试、群聊二维码重试的浏览器回归位于 [file-transfer.spec.ts](../../pams-web/e2e/file-transfer.spec.ts)。在目标预发入口重做进度和取消检查，将结果与本次部署的提交、镜像及脚本 JSON 一起留档。
