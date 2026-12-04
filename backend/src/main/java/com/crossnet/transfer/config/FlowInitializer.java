package com.crossnet.transfer.config;

import com.crossnet.transfer.entity.FlowDefinition;
import com.crossnet.transfer.entity.FlowNode;
import com.crossnet.transfer.repository.FlowDefinitionRepository;
import com.crossnet.transfer.security.PermissionCodes;
import com.crossnet.transfer.service.FlowService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 幂等种子内置 DEFAULT 单节点审批流（builtin=true）：
 * 节点 1 PERMISSION task:approve，signType ANY。须先于业务使用，权限点由 RbacInitializer 种子化。
 */
@Component
@Order(15)
public class FlowInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(FlowInitializer.class);

    private final FlowDefinitionRepository flowRepository;

    public FlowInitializer(FlowDefinitionRepository flowRepository) {
        this.flowRepository = flowRepository;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (flowRepository.existsByCode(FlowService.DEFAULT_FLOW_CODE)) {
            return;
        }
        FlowDefinition definition = new FlowDefinition();
        definition.setCode(FlowService.DEFAULT_FLOW_CODE);
        definition.setName("默认审批流");
        definition.setDescription("单节点：任意审批人通过即可摆渡");
        definition.setEnabled(true);
        definition.setBuiltin(true);

        FlowNode node = new FlowNode();
        node.setFlow(definition);
        node.setNodeOrder(1);
        node.setName("审批");
        node.setApproverType(FlowNode.APPROVER_TYPE_PERMISSION);
        node.setApproverValue(PermissionCodes.TASK_APPROVE);
        node.setSignType(FlowNode.SIGN_TYPE_ANY);
        definition.setNodes(List.of(node));

        flowRepository.save(definition);
        log.info("已初始化内置审批流 {}", FlowService.DEFAULT_FLOW_CODE);
    }
}