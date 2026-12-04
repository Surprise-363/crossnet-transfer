@echo off
rem ============================================================
rem 复制本文件为 db-config.cmd，并填写虚拟机中 MySQL 的连接信息。
rem db-config.cmd 已被 .gitignore 忽略，可安全保存密码。
rem ============================================================

set DB_HOST=192.168.56.101
set DB_PORT=3306
set DB_NAME=crossnet_transfer
set DB_USER=root
set DB_PASSWORD=your_password

rem 可选配置
set SERVER_PORT=8080
rem set STORAGE_ROOT=D:\crossnet-storage
rem set JWT_SECRET=please-change-this-signing-key-in-production
rem set CORS_ORIGINS=http://localhost:5173,http://127.0.0.1:5173