package com.crossnet.transfer.service;

/**
 * 定时任务处理器。每个实现声明唯一 code，由 JobService 注册为 code→处理器 的映射。
 * run() 中的业务异常会被调度器捕获并记为 FAILED，不影响其它任务。
 */
public interface JobHandler {

    String code();

    void run();
}