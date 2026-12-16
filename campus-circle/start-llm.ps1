# 启动校园圈，并启用 DeepSeek 知识库问答。
# 密钥放在同目录的 llm.key（已在 .gitignore 中忽略），也可用环境变量覆盖。

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$keyFile = Join-Path $root 'llm.key'

if (-not $env:LLM_API_KEY -and (Test-Path $keyFile)) {
  $env:LLM_API_KEY = (Get-Content $keyFile -Raw).Trim()
}

if (-not $env:LLM_BASE_URL) { $env:LLM_BASE_URL = 'https://api.deepseek.com/v1' }
if (-not $env:LLM_MODEL) { $env:LLM_MODEL = 'deepseek-flash' }
if (-not $env:LLM_TIMEOUT) { $env:LLM_TIMEOUT = '30' }

Write-Host "知识库 LLM：$env:LLM_MODEL @ $env:LLM_BASE_URL"
Set-Location $root
node server.js
