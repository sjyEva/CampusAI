# CampusAI 项目技能

打开 CampusAI 仓库根目录后，Codex 会从 `.agents/skills` 读取随仓库提供的 23 项技能，包括 Superpowers、`$code-reviewer` 和 `$webapp-testing`。

另外 10 项来自 [enterprise-grade-skill](https://github.com/mengxiangjialong/enterprise-grade-skill)。上游未附再分发许可证，技能文件由组员从上游直接下载。需要 Python 3 和可访问 GitHub 的本地网络。在本地 Windows PowerShell 中进入 CampusAI 仓库根目录执行以下命令，然后在 Codex 开始下一轮。

```powershell
python scripts/install-sdlc-skills.py
```

脚本固定了上游提交，已安装的技能会保留。其他系统可使用对应的 Python 3 命令运行同一个脚本。

## 运行依赖

以下命令适用于本地 Windows PowerShell。`$pair-programming` 的会话管理使用 Ruflo CLI，`$webapp-testing` 使用 Python Playwright 和无头 Chromium。

```powershell
npm.cmd install --global ruflo@3.85.0
python -m pip install playwright
python -m playwright install --only-shell chromium
```

CampusAI 使用 Spring Boot、Vue 3 和 uni-app。`cache-components` 适用于 Next.js，`frontend-code-review` 对应 Dify 的 React 前端，`fullstack-developer` 主要面向 React 和 Node.js。`brand-guidelines` 提供 Anthropic 的品牌规范。

各项来源和固定版本见 [SOURCES.md](SOURCES.md)。上游许可证保存在随仓库提供的技能目录中。
