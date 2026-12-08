package com.crossnet.transfer.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "transfer_task")
public class TransferTask {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 40)
    private String taskNo;

    @Column(nullable = false, length = 120)
    private String title;

    @Column(length = 500)
    private String remark;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sender_id")
    private User sender;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "receiver_id")
    private User receiver;

    @Column(nullable = false, length = 50)
    private String senderZone;

    @Column(nullable = false, length = 50)
    private String receiverZone;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TaskStatus status = TaskStatus.DRAFT;

    /** 提交审批时使用的审批流编码；为空则取系统默认流程。 */
    @Column(length = 50)
    private String flowCode;

    @Column(nullable = false, length = 255)
    private String fileName;

    @Column(nullable = false)
    private long fileSize;

    @Column(nullable = false, length = 64)
    private String fileSha256;

    @Column(length = 120)
    private String detectedMimeType;

    /** 数据密级 code 快照；历史任务可能为空（视为默认密级）。 */
    @Column(length = 50)
    private String securityLevelCode;

    private Instant expireAt;

    /** 按留存策略物理清理的时间；非空表示释放区文件已删除，禁止再下载。 */
    private Instant purgedAt;

    @Column(nullable = false)
    private int maxDownloads = 0;

    @Column(nullable = false)
    private int downloadCount = 0;

    @Column(nullable = false)
    private int chunkSize;

    @Column(nullable = false)
    private int totalChunks;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UploadStatus uploadStatus = UploadStatus.NOT_STARTED;

    @Column(length = 500)
    private String quarantinePath;

    @Column(length = 500)
    private String releasedPath;

    /** 文件是否以 AES-256-GCM 密文落盘；历史明文任务为 false。 */
    @Column(nullable = false)
    private boolean encrypted = false;

    /** 文件 IV（Base64，12 字节）；仅加密任务有值。 */
    @Column(length = 64)
    private String encryptionIv;

    /** KEK 包裹后的 DEK（Base64(wrapIv||wrappedDek)）；清空即 crypto-erase。 */
    @Column(length = 128)
    private String wrappedKey;

    /** 加密时使用的密钥版本（当前仅单 KEK，保留用于未来轮换）。 */
    @Column(nullable = false)
    private int keyVersion = 1;

    /** 病毒扫描结论：CLEAN/INFECTED/ERROR/SKIPPED；历史任务为空表示尚未扫描。 */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private ScanStatus virusScanStatus;

    /** 病毒扫描详情（引擎返回的签名名等），最多 500 字符；不含文件内容。 */
    @Column(length = 500)
    private String virusScanDetail;

    private Instant virusScannedAt;

    /** DLP 结论：CLEAN/HIT/ERROR/SKIPPED；历史任务为空表示尚未扫描。 */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private ScanStatus dlpStatus;

    /** DLP 摘要（命中规则名/次数），最多 2000 字符；不保存匹配原文。 */
    @Column(length = 2000)
    private String dlpDetail;

    private Instant dlpScannedAt;

    /** 所属批量父任务；可空（普通单文件任务）。不级联删除，批次删除不影响子任务。 */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "batch_id")
    private TransferBatch batch;

    /** 秒传来源任务 id：非空表示本任务通过同安全域去重复用了已有 released 文件，跳过了上传。 */
    private Long dedupSourceTaskId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewer_id")
    private User reviewer;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assigned_approver_id")
    private User assignedApprover;

    private Instant approvalDueAt;

    private Instant lastReminderAt;

    @Column(length = 500)
    private String reviewComment;

    private Instant submittedAt;

    private Instant reviewedAt;

    private Instant transferredAt;

    private Instant receivedAt;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @PrePersist
    public void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTaskNo() {
        return taskNo;
    }

    public void setTaskNo(String taskNo) {
        this.taskNo = taskNo;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public User getSender() {
        return sender;
    }

    public void setSender(User sender) {
        this.sender = sender;
    }

    public User getReceiver() {
        return receiver;
    }

    public void setReceiver(User receiver) {
        this.receiver = receiver;
    }

    public String getSenderZone() {
        return senderZone;
    }

    public void setSenderZone(String senderZone) {
        this.senderZone = senderZone;
    }

    public String getReceiverZone() {
        return receiverZone;
    }

    public void setReceiverZone(String receiverZone) {
        this.receiverZone = receiverZone;
    }

    public TaskStatus getStatus() {
        return status;
    }

    public void setStatus(TaskStatus status) {
        this.status = status;
    }

    public String getFlowCode() {
        return flowCode;
    }

    public void setFlowCode(String flowCode) {
        this.flowCode = flowCode;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public long getFileSize() {
        return fileSize;
    }

    public void setFileSize(long fileSize) {
        this.fileSize = fileSize;
    }

    public String getFileSha256() {
        return fileSha256;
    }

    public void setFileSha256(String fileSha256) {
        this.fileSha256 = fileSha256;
    }

    public String getDetectedMimeType() {
        return detectedMimeType;
    }

    public void setDetectedMimeType(String detectedMimeType) {
        this.detectedMimeType = detectedMimeType;
    }

    public Instant getExpireAt() {
        return expireAt;
    }

    public void setExpireAt(Instant expireAt) {
        this.expireAt = expireAt;
    }

    public String getSecurityLevelCode() {
        return securityLevelCode;
    }

    public void setSecurityLevelCode(String securityLevelCode) {
        this.securityLevelCode = securityLevelCode;
    }

    public Instant getPurgedAt() {
        return purgedAt;
    }

    public void setPurgedAt(Instant purgedAt) {
        this.purgedAt = purgedAt;
    }

    public int getMaxDownloads() {
        return maxDownloads;
    }

    public void setMaxDownloads(int maxDownloads) {
        this.maxDownloads = maxDownloads;
    }

    public int getDownloadCount() {
        return downloadCount;
    }

    public void setDownloadCount(int downloadCount) {
        this.downloadCount = downloadCount;
    }

    public int getChunkSize() {
        return chunkSize;
    }

    public void setChunkSize(int chunkSize) {
        this.chunkSize = chunkSize;
    }

    public int getTotalChunks() {
        return totalChunks;
    }

    public void setTotalChunks(int totalChunks) {
        this.totalChunks = totalChunks;
    }

    public UploadStatus getUploadStatus() {
        return uploadStatus;
    }

    public void setUploadStatus(UploadStatus uploadStatus) {
        this.uploadStatus = uploadStatus;
    }

    public String getQuarantinePath() {
        return quarantinePath;
    }

    public void setQuarantinePath(String quarantinePath) {
        this.quarantinePath = quarantinePath;
    }

    public String getReleasedPath() {
        return releasedPath;
    }

    public void setReleasedPath(String releasedPath) {
        this.releasedPath = releasedPath;
    }

    public boolean isEncrypted() {
        return encrypted;
    }

    public void setEncrypted(boolean encrypted) {
        this.encrypted = encrypted;
    }

    public String getEncryptionIv() {
        return encryptionIv;
    }

    public void setEncryptionIv(String encryptionIv) {
        this.encryptionIv = encryptionIv;
    }

    public String getWrappedKey() {
        return wrappedKey;
    }

    public void setWrappedKey(String wrappedKey) {
        this.wrappedKey = wrappedKey;
    }

    public int getKeyVersion() {
        return keyVersion;
    }

    public void setKeyVersion(int keyVersion) {
        this.keyVersion = keyVersion;
    }

    public User getReviewer() {
        return reviewer;
    }

    public ScanStatus getVirusScanStatus() {
        return virusScanStatus;
    }

    public void setVirusScanStatus(ScanStatus virusScanStatus) {
        this.virusScanStatus = virusScanStatus;
    }

    public String getVirusScanDetail() {
        return virusScanDetail;
    }

    public void setVirusScanDetail(String virusScanDetail) {
        this.virusScanDetail = virusScanDetail;
    }

    public Instant getVirusScannedAt() {
        return virusScannedAt;
    }

    public void setVirusScannedAt(Instant virusScannedAt) {
        this.virusScannedAt = virusScannedAt;
    }

    public ScanStatus getDlpStatus() {
        return dlpStatus;
    }

    public void setDlpStatus(ScanStatus dlpStatus) {
        this.dlpStatus = dlpStatus;
    }

    public String getDlpDetail() {
        return dlpDetail;
    }

    public void setDlpDetail(String dlpDetail) {
        this.dlpDetail = dlpDetail;
    }

    public Instant getDlpScannedAt() {
        return dlpScannedAt;
    }

    public void setDlpScannedAt(Instant dlpScannedAt) {
        this.dlpScannedAt = dlpScannedAt;
    }

    public TransferBatch getBatch() {
        return batch;
    }

    public void setBatch(TransferBatch batch) {
        this.batch = batch;
    }

    public Long getDedupSourceTaskId() {
        return dedupSourceTaskId;
    }

    public void setDedupSourceTaskId(Long dedupSourceTaskId) {
        this.dedupSourceTaskId = dedupSourceTaskId;
    }

    public void setReviewer(User reviewer) {
        this.reviewer = reviewer;
    }

    public User getAssignedApprover() {
        return assignedApprover;
    }

    public void setAssignedApprover(User assignedApprover) {
        this.assignedApprover = assignedApprover;
    }

    public Instant getApprovalDueAt() {
        return approvalDueAt;
    }

    public void setApprovalDueAt(Instant approvalDueAt) {
        this.approvalDueAt = approvalDueAt;
    }

    public Instant getLastReminderAt() {
        return lastReminderAt;
    }

    public void setLastReminderAt(Instant lastReminderAt) {
        this.lastReminderAt = lastReminderAt;
    }

    public String getReviewComment() {
        return reviewComment;
    }

    public void setReviewComment(String reviewComment) {
        this.reviewComment = reviewComment;
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public void setSubmittedAt(Instant submittedAt) {
        this.submittedAt = submittedAt;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }

    public void setReviewedAt(Instant reviewedAt) {
        this.reviewedAt = reviewedAt;
    }

    public Instant getTransferredAt() {
        return transferredAt;
    }

    public void setTransferredAt(Instant transferredAt) {
        this.transferredAt = transferredAt;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public void setReceivedAt(Instant receivedAt) {
        this.receivedAt = receivedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}