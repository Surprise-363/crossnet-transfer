@echo off
setlocal
cd /d "%~dp0frontend"

if not exist "node_modules" (
  echo 正在安装前端依赖...
  call npm install --no-audit --no-fund
)

echo ==========================================
echo  跨网文件传输系统 - 前端
echo  访问地址: http://localhost:5173
echo ==========================================

call npm run dev
endlocal
pause