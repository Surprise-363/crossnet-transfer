package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.dto.CreateFlowRequest;
import com.crossnet.transfer.dto.FlowDefinitionDto;
import com.crossnet.transfer.dto.FlowNodeRequest;
import com.crossnet.transfer.dto.FlowOptionDto;
import com.crossnet.transfer.dto.UpdateFlowRequest;
import com.crossnet.transfer.entity.FlowDefinition;
import com.crossnet.transfer.entity.FlowNode;
import com.crossnet.transfer.entity.TaskFlowInstance;
import com.crossnet.transfer.entity.TaskFlowNodeInstance;
import com.crossnet.transfer.entity.TransferTask;
import com.crossnet.transfer.repository.FlowDefinitionRepository;
import com.crossnet.transfer.repository.SysPermissionRepository;
import com.crossnet.transfer.repository.TaskFlowInstanceRepository;
import com.crossnet.transfer.repository.TaskFlowNodeInstanceRepository;
import com.crossnet.transfer.repository.TransferTaskRepository;
import com.crossnet.transfer.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 审批流引擎：流程定义 CRUD、提交时解析流程并实例化节点。
 *
 * 会签（signType=ALL）限制说明：C 期节点完成判定统一按 ANY 处理——当前节点任一合法审批人
 * 通过即视为该节点完成并推进到下一节点。模型保留 ALL 取值与节点快照，待后续迭代实现
 * “需全部审批人通过才完成节点”的会签语义（届时需为每个节点维护多人审批明细）。
 */
@Service
public class FlowService {

    public static final String DEFAULT_FLOW_CODE = "DEFAULT";

    private final FlowDefinitionRepository flowRepository;
    private final TaskFlowInstanceRepository instanceRepository;
    private final TaskFlowNodeInstanceRepository nodeInstanceRepository;
    private final SysPermissionRepository permissionRepository;
    private final UserRepository userRepository;
    private final TransferTaskRepository taskRepository;
    private final ConfigService configService;
    private final AuditService auditService;

    public FlowService(FlowDefinitionRepository flowRepository,
                       TaskFlowInstanceRepository instanceRepository,
                       TaskFlowNodeInstanceRepository nodeInstanceRepository,
                       SysPermissionRepository permissionRepository,
                       UserRepository userRepository,
                       TransferTaskRepository taskRepository,
                       ConfigService configService,
                       AuditService auditService) {
        this.flowRepository = flowRepository;
        this.instanceRepository = instanceRepository;
        this.nodeInstanceRepository = nodeInstanceRepository;
        this.permissionRepository = permissionRepository;
        this.userRepository = userRepository;
        this.taskRepository = taskRepository;
        this.configService = configService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<FlowOptionDto> listEnabled() {
        return flowRepository.findByEnabledTrueOrderByIdAsc().stream()
                .map(flow -> new FlowOptionDto(flow.getId(), flow.getCode(), flow.getName()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<FlowDefinitionDto> list() {
        return flowRepository.findAllByOrderByIdAsc().stream().map(FlowDefinitionDto::from).toList();
    }

    @Transactional
    public FlowDefinitionDto create(CreateFlowRequest request) {
        String code = request.code().trim();
        if (flowRepository.existsByCode(code)) {
            throw ApiException.conflict("流程编码已存在：" + code);
        }
        FlowDefinition definition = new FlowDefinition();
        definition.setCode(code);
        definition.setName(request.name().trim());
        definition.setDescription(request.description());
        definition.setEnabled(true);
        definition.setBuiltin(false);
        definition.setNodes(buildNodes(definition, request.nodes()));
        flowRepository.save(definition);
        auditService.record("创建审批流", "FLOW", definition.getId(),
                "创建审批流 " + code + "，节点数 " + definition.getNodes().size());
        return FlowDefinitionDto.from(definition);
    }

    @Transactional
    public FlowDefinitionDto update(Long id, UpdateFlowRequest request) {
        FlowDefinition definition = require(id);
        definition.setName(request.name().trim());
        definition.setDescription(request.description());
        if (request.enabled() != null) {
            definition.setEnabled(request.enabled());
        }
        if (request.nodes() != null) {
            List<FlowNode> replacement = buildNodes(definition, request.nodes());
            definition.getNodes().clear();
            definition.getNodes().addAll(replacement);
        }
        flowRepository.save(definition);
        auditService.record("修改审批流", "FLOW", definition.getId(),
                "更新审批流 " + definition.getCode() + "，节点数 " + definition.getNodes().size()
                        + "，启用：" + definition.isEnabled());
        return FlowDefinitionDto.from(definition);
    }

    @Transactional
    public void delete(Long id) {
        FlowDefinition definition = require(id);
        if (definition.isBuiltin()) {
            throw ApiException.badRequest("内置审批流不允许删除");
        }
        if (instanceRepository.existsByFlowId(id) || taskRepository.existsByFlowCode(definition.getCode())) {
            throw ApiException.conflict("审批流已被传输任务引用，无法删除");
        }
        flowRepository.delete(definition);
        auditService.record("删除审批流", "FLOW", id, "删除审批流 " + definition.getCode());
    }

    /** 创建任务时校验所选流程存在且启用。 */
    @Transactional(readOnly = true)
    public void assertSelectable(String code) {
        FlowDefinition definition = flowRepository.findByCode(code)
                .orElseThrow(() -> ApiException.badRequest("审批流不存在：" + code));
        if (!definition.isEnabled()) {
            throw ApiException.badRequest("审批流已停用：" + code);
        }
    }

    /**
     * 提交审批时解析流程：task.flowCode 优先，否则取系统默认流程编码，
     * 找不到（或已停用）则回退到内置 DEFAULT 单节点流程。
     */
    @Transactional(readOnly = true)
    public FlowDefinition resolveDefinition(TransferTask task) {
        String code = task.getFlowCode();
        if (code == null || code.isBlank()) {
            code = configService.get(ConfigService.APPROVAL_DEFAULT_FLOW);
        }
        if (code == null || code.isBlank()) {
            code = DEFAULT_FLOW_CODE;
        }
        String resolved = code.trim();
        return flowRepository.findByCode(resolved).filter(FlowDefinition::isEnabled)
                .orElseGet(() -> flowRepository.findByCode(DEFAULT_FLOW_CODE).filter(FlowDefinition::isEnabled)
                        .orElseThrow(() -> new IllegalStateException("内置 DEFAULT 审批流程缺失")));
    }

    /** 实例化流程：生成 ACTIVE 实例与各节点 PENDING 快照，currentNodeOrder=1。 */
    @Transactional
    public TaskFlowInstance startFlow(TransferTask task) {
        FlowDefinition definition = resolveDefinition(task);
        TaskFlowInstance instance = new TaskFlowInstance();
        instance.setTask(task);
        instance.setFlow(definition);
        instance.setCurrentNodeOrder(1);
        instance.setStatus(TaskFlowInstance.STATUS_ACTIVE);
        instanceRepository.save(instance);
        for (FlowNode node : definition.getNodes()) {
            TaskFlowNodeInstance nodeInstance = new TaskFlowNodeInstance();
            nodeInstance.setInstance(instance);
            nodeInstance.setNodeOrder(node.getNodeOrder());
            nodeInstance.setName(node.getName());
            nodeInstance.setApproverType(node.getApproverType());
            nodeInstance.setApproverValue(node.getApproverValue());
            nodeInstance.setSignType(node.getSignType());
            nodeInstance.setStatus(TaskFlowNodeInstance.STATUS_PENDING);
            nodeInstanceRepository.save(nodeInstance);
        }
        return instance;
    }

    private FlowDefinition require(Long id) {
        return flowRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("审批流不存在"));
    }

    private List<FlowNode> buildNodes(FlowDefinition definition, List<FlowNodeRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            throw ApiException.badRequest("至少需要一个审批节点");
        }
        List<FlowNodeRequest> sorted = new ArrayList<>(requests);
        sorted.sort(Comparator.comparingInt(FlowNodeRequest::nodeOrder));
        Set<Integer> orders = new HashSet<>();
        int expected = 1;
        for (FlowNodeRequest request : sorted) {
            if (!orders.add(request.nodeOrder())) {
                throw ApiException.badRequest("节点序号重复：" + request.nodeOrder());
            }
            if (request.nodeOrder() != expected) {
                throw ApiException.badRequest("节点序号必须从 1 开始连续递增");
            }
            expected++;
        }
        List<FlowNode> nodes = new ArrayList<>();
        for (FlowNodeRequest request : sorted) {
            nodes.add(toNode(definition, request));
        }
        return nodes;
    }

    private FlowNode toNode(FlowDefinition definition, FlowNodeRequest request) {
        String approverType = request.approverType().trim().toUpperCase();
        String approverValue = request.approverValue().trim();
        if (FlowNode.APPROVER_TYPE_PERMISSION.equals(approverType)) {
            if (!permissionRepository.existsByCode(approverValue)) {
                throw ApiException.badRequest("权限点不存在：" + approverValue);
            }
        } else if (FlowNode.APPROVER_TYPE_USER.equals(approverType)) {
            long userId;
            try {
                userId = Long.parseLong(approverValue);
            } catch (NumberFormatException ex) {
                throw ApiException.badRequest("USER 节点的审批人取值必须为用户 id");
            }
            if (!userRepository.existsById(userId)) {
                throw ApiException.badRequest("审批人用户不存在：" + approverValue);
            }
        } else {
            throw ApiException.badRequest("审批人类型仅支持 PERMISSION 或 USER");
        }
        String signType = request.signType() == null || request.signType().isBlank()
                ? FlowNode.SIGN_TYPE_ANY : request.signType().trim().toUpperCase();
        if (!FlowNode.SIGN_TYPE_ANY.equals(signType) && !FlowNode.SIGN_TYPE_ALL.equals(signType)) {
            throw ApiException.badRequest("签署类型仅支持 ANY 或 ALL");
        }
        FlowNode node = new FlowNode();
        node.setFlow(definition);
        node.setNodeOrder(request.nodeOrder());
        node.setName(request.name().trim());
        node.setApproverType(approverType);
        node.setApproverValue(approverValue);
        node.setSignType(signType);
        return node;
    }
}