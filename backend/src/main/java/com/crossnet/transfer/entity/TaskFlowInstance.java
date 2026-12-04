package com.crossnet.transfer.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * 任务审批流实例。每次提交审批生成一个实例（驳回后重新提交会生成新实例）。
 * status：ACTIVE（审批中）/ COMPLETED（全部节点通过）/ REJECTED（某节点驳回）。
 */
@Entity
@Table(name = "task_flow_instance")
public class TaskFlowInstance {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_REJECTED = "REJECTED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "task_id")
    private TransferTask task;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "flow_id")
    private FlowDefinition flow;

    @Column(nullable = false)
    private int currentNodeOrder = 1;

    @Column(nullable = false, length = 20)
    private String status = STATUS_ACTIVE;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public TransferTask getTask() {
        return task;
    }

    public void setTask(TransferTask task) {
        this.task = task;
    }

    public FlowDefinition getFlow() {
        return flow;
    }

    public void setFlow(FlowDefinition flow) {
        this.flow = flow;
    }

    public int getCurrentNodeOrder() {
        return currentNodeOrder;
    }

    public void setCurrentNodeOrder(int currentNodeOrder) {
        this.currentNodeOrder = currentNodeOrder;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}