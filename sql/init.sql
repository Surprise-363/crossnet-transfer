-- 跨网文件传输系统数据库初始化
-- 在虚拟机 MySQL 中执行：mysql -uroot -p < init.sql
-- 表结构由后端 JPA (ddl-auto=update) 在首次启动时自动创建

CREATE DATABASE IF NOT EXISTS crossnet_transfer
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

-- 如需为应用单独建账号（可选）：
-- CREATE USER IF NOT EXISTS 'crossnet'@'%' IDENTIFIED BY 'Crossnet@123';
-- GRANT ALL PRIVILEGES ON crossnet_transfer.* TO 'crossnet'@'%';
-- FLUSH PRIVILEGES;