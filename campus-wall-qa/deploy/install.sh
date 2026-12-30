#!/usr/bin/env bash
# 校园墙 AI 问答子系统 · 华为云 Ubuntu 22.04 一键安装脚本
# 用法：sudo bash install.sh [--admin-key 强密钥] [--port 8080] [--demo true|false]
# 前提：本脚本同级目录下存在 app.jar，可选 config/*.txt
set -euo pipefail

APP_DIR="/opt/campus-wall-qa"
APP_USER="campus"
PORT=8080
ADMIN_KEY=""
DEMO="true"
SERVICE="campus-wall-qa"
ENV_FILE="/etc/campus-wall-qa.env"

while [[ $# -gt 0 ]]; do
    case "$1" in
        --port) PORT="$2"; shift 2 ;;
        --admin-key) ADMIN_KEY="$2"; shift 2 ;;
        --demo) DEMO="$2"; shift 2 ;;
        -h|--help)
            echo "用法: sudo bash install.sh [--admin-key 强密钥] [--port 8080] [--demo true|false]"
            exit 0
            ;;
        *) echo "未知参数: $1"; exit 1 ;;
    esac
done

if [[ $EUID -ne 0 ]]; then
    echo "[!] 请使用 sudo 执行本脚本"
    exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [[ ! -f "$SCRIPT_DIR/app.jar" ]]; then
    echo "[!] 缺少 $SCRIPT_DIR/app.jar，请先上传部署包"
    exit 1
fi

echo "[1/7] 安装 JDK 17 与 Nginx ..."
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq openjdk-17-jre-headless nginx curl tar >/dev/null

if ! command -v java >/dev/null 2>&1; then
    echo "[!] JDK 安装失败，请手动检查 apt 源"
    exit 1
fi

echo "[2/7] 创建运行用户与目录 ..."
if ! id -u "$APP_USER" >/dev/null 2>&1; then
    useradd -r -m -d "$APP_DIR" -s /usr/sbin/nologin "$APP_USER"
fi
install -d -o "$APP_USER" -g "$APP_USER" "$APP_DIR" "$APP_DIR/config" "$APP_DIR/logs"

echo "[3/7] 部署程序与配置 ..."
install -m 640 -o "$APP_USER" -g "$APP_USER" "$SCRIPT_DIR/app.jar" "$APP_DIR/app.jar"
if compgen -G "$SCRIPT_DIR/config/*.txt" >/dev/null; then
    cp -f "$SCRIPT_DIR"/config/*.txt "$APP_DIR/config"/
    chown -R "$APP_USER:$APP_USER" "$APP_DIR/config"
    chmod 640 "$APP_DIR/config/"*.txt
fi
chown -R "$APP_USER:$APP_USER" "$APP_DIR/logs"

echo "[4/7] 写入环境变量 ..."
GENERATED_KEY=0
if [[ -z "$ADMIN_KEY" ]]; then
    if command -v openssl >/dev/null 2>&1; then
        ADMIN_KEY="$(openssl rand -hex 16)"
    else
        ADMIN_KEY="$(head -c 64 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | cut -c1-24)"
    fi
    GENERATED_KEY=1
fi
EXISTING_LLM_KEY=""
if [[ -f "$ENV_FILE" ]]; then
    EXISTING_LLM_KEY="$(grep '^DEEPSEEK_API_KEY=' "$ENV_FILE" | cut -d= -f2- || true)"
fi
LLM_KEY="${DEEPSEEK_API_KEY:-$EXISTING_LLM_KEY}"
cat > "$ENV_FILE" <<EOF
# 管理后台密钥（请妥善保管）
ADMIN_KEY=$ADMIN_KEY
# DeepSeek 模型密钥；留空则回退模板回答
DEEPSEEK_API_KEY=$LLM_KEY
# 服务端口，仅本机监听，由 Nginx 反代
PORT=$PORT
# 是否保留演示数据（热榜 / 日志 / 复核样例）
QA_DEMO_SEED=$DEMO
EOF
chmod 600 "$ENV_FILE"
chown root:root "$ENV_FILE"
if [[ -z "$LLM_KEY" ]]; then
    echo "[提示] 未配置 DEEPSEEK_API_KEY，将以模板回答运行；编辑 $ENV_FILE 后执行 systemctl restart $SERVICE 即可接入模型。"
fi

echo "[5/7] 注册 systemd 服务 ..."
cat > "/etc/systemd/system/$SERVICE.service" <<EOF
[Unit]
Description=Campus Wall QA Service
After=network.target

[Service]
Type=simple
User=$APP_USER
Group=$APP_USER
WorkingDirectory=$APP_DIR
EnvironmentFile=$ENV_FILE
ExecStart=/usr/bin/java -Xms512m -Xmx1024m -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai -jar $APP_DIR/app.jar --server $PORT
Restart=always
RestartSec=5
SuccessExitStatus=143
StandardOutput=journal
StandardError=journal
NoNewPrivileges=true
PrivateTmp=true

[Install]
WantedBy=multi-user.target
EOF
systemctl daemon-reload
systemctl enable "$SERVICE" >/dev/null 2>&1
systemctl restart "$SERVICE"

echo "[6/7] 配置 Nginx 反向代理（HTTP 80）..."
cat > /etc/nginx/sites-available/campus-wall-qa <<EOF
server {
    listen 80 default_server;
    listen [::]:80 default_server;
    server_name _;
    client_max_body_size 10m;

    location / {
        proxy_pass http://127.0.0.1:$PORT;
        proxy_http_version 1.1;
        proxy_set_header Host \$host;
        proxy_set_header X-Real-IP \$remote_addr;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;
        proxy_buffering off;
        proxy_cache off;
        proxy_read_timeout 300s;
        proxy_send_timeout 300s;
    }
}
EOF
ln -sf /etc/nginx/sites-available/campus-wall-qa /etc/nginx/sites-enabled/campus-wall-qa
rm -f /etc/nginx/sites-enabled/default
if ! nginx -t; then
    echo "[!] Nginx 配置校验失败，请检查上方输出"
    exit 1
fi
systemctl reload nginx
if command -v ufw >/dev/null 2>&1 && ufw status 2>/dev/null | grep -q "Status: active"; then
    ufw allow 80/tcp >/dev/null 2>&1 || true
fi

echo "[7/7] 等待服务就绪 ..."
HEALTH_OK=0
for _ in $(seq 1 30); do
    if curl -fsS "http://127.0.0.1:$PORT/api/health" >/dev/null 2>&1; then
        HEALTH_OK=1
        break
    fi
    sleep 1
done

PUBLIC_IP="$(curl -fsS --max-time 3 https://ifconfig.me 2>/dev/null \
    || curl -fsS --max-time 3 https://ip.sb 2>/dev/null \
    || hostname -I | awk '{print $1}')"

echo
echo "================ 部署完成 ================"
echo "问答控制台 : http://$PUBLIC_IP/"
echo "管理后台   : http://$PUBLIC_IP/admin"
echo "管理密钥   : $ADMIN_KEY"
echo "服务管理   : systemctl status|restart|stop $SERVICE"
echo "服务日志   : journalctl -u $SERVICE -n 100 --no-pager"
echo "应用日志   : $APP_DIR/logs/qa-operation.log"
if [[ $HEALTH_OK -eq 1 ]]; then
    echo "健康检查   : 通过（/api/health 返回 UP）"
else
    echo "健康检查   : 未通过，请执行 journalctl -u $SERVICE -n 60 --no-pager 查看原因"
fi
if [[ $GENERATED_KEY -eq 1 ]]; then
    echo "提示       : 以上管理密钥为自动生成，请立即保存。"
fi
echo
echo "后续步骤："
echo "1. 华为云安全组需放行 80（22 建议只允许你的 IP），不要放行 $PORT。"
echo "2. 域名备案完成后，将域名 A 记录指向本机，再执行："
echo "   apt install -y certbot python3-certbot-nginx && certbot --nginx -d 你的域名"
echo "3. 需要接入模型时编辑 $ENV_FILE 填写 DEEPSEEK_API_KEY，然后重启服务。"
echo "=========================================="
