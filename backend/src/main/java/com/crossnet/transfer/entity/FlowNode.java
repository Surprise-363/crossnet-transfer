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
 * 审批流节点定义。
 * approverType：PERMISSION（拥有 approverValue 权限点的人可审批）或 USER（approverValue 为用户 id）。
 * signType：ANY（一人通过即节点完成）或 ALL（会签）。
 * 注意：C 期 ALL 会签暂按 ANY 处理（一人通过即完成），模型保留 ALL 以便后续实现会签，
 * 详见 FlowService 中节点完成逻辑的说明。
 */
@Entity
@Table(name = "flow_node")
public class FlowNode {

    public static final String APPROVER_TYPE_PERMISSION = "PERMISSION";
    public static final String APPROVER_TYPE_USER = "USER";
    public static final String SIGN_TYPE_ANY = "ANY";
    public static final String SIGN_TYPE_ALL = "ALL";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "flow_id")
    private FlowDefinition flow;

    @Column(nullable = false)
    private int nodeOrder;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 20)
    private String approverType;

    @Column(nullable = false, length = 100)
    private String approverValue;

    @Column(nullable = false, length = 10)
    private String signType = SIGN_TYPE_ANY;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public FlowDefinition getFlow() {
        return flow;
    }

    public void setFlow(FlowDefinition flow) {
        this.flow = flow;
    }

    public int getNodeOrder() {
        return nodeOrder;
    }

    public void setNodeOrder(int nodeOrder) {
        this.nodeOrder = nodeOrder;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getApproverType() {
        return approverType;
    }

    public void setApproverType(String approverType) {
        this.approverType = approverType;
    }

    public String getApproverValue() {
        return approverValue;
    }

    public void setApproverValue(String approverValue) {
        this.approverValue = approverValue;
    }

    public String getSignType() {
        return signType;
    }

    public void setSignType(String signType) {
        this.signType = signType;
    }
}