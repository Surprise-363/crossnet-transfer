-- 清理 scripts/e2e-test.mjs 产生的验收数据
-- 在 MySQL 中执行：
--   docker exec -i mysql84 mysql -uroot -p"$MYSQL_ROOT_PASSWORD" crossnet_transfer < scripts/cleanup-e2e.sql

START TRANSACTION;

DELETE c FROM chunk_record c
JOIN transfer_task t ON c.task_id = t.id
WHERE t.title LIKE 'E2E %';

DELETE a FROM approval_record a
JOIN transfer_task t ON a.task_id = t.id
WHERE t.title LIKE 'E2E %';

DELETE e FROM task_event e
JOIN transfer_task t ON e.task_id = t.id
WHERE t.title LIKE 'E2E %';

DELETE ni FROM task_flow_node_instance ni
JOIN task_flow_instance i ON ni.instance_id = i.id
JOIN transfer_task t ON i.task_id = t.id
WHERE t.title LIKE 'E2E %';

DELETE i FROM task_flow_instance i
JOIN transfer_task t ON i.task_id = t.id
WHERE t.title LIKE 'E2E %';

DELETE FROM transfer_task WHERE title LIKE 'E2E %';

-- 批量父任务：子任务删除后再删批次（transfer_task.batch_id 外键）
DELETE FROM transfer_batch WHERE title LIKE 'E2E %';

DELETE FROM audit_log WHERE detail LIKE '%E2E %' OR detail LIKE '%e2e-%';

COMMIT;