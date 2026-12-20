package com.sep490.slms2026.controller;

import com.sep490.slms2026.dto.response.TenantContractDetailResponse.EquipmentItem;
import com.sep490.slms2026.dto.response.TenantContractDocumentResponse;
import com.sep490.slms2026.dto.response.TenantContractResponse;
import com.sep490.slms2026.security.CustomUserDetails;
import com.sep490.slms2026.security.SecurityUtils;
import com.sep490.slms2026.service.TenantContractDocumentService;
import com.sep490.slms2026.service.TenantOnboardingService;
import com.sep490.slms2026.service.PropertyAccessService;
import com.sep490.slms2026.dto.request.ConfirmContractRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Các thao tác trên hợp đồng thuê theo ID (thanh toán cọc, xác nhận, xuất file, xem trạng thái).
 */
@RestController
@RequestMapping("/api/v1/tenant-contracts")
@RequiredArgsConstructor
public class TenantContractActionController {

    private final TenantOnboardingService tenantOnboardingService;
    private final TenantContractDocumentService tenantContractDocumentService;
    private final PropertyAccessService propertyAccessService;

    private boolean hasRole(CustomUserDetails user, com.sep490.slms2026.enums.Role role) {
        return user.getAuthorities().stream().anyMatch(a -> role.name().equals(a.getAuthority()));
    }

    private String getHighestRole(CustomUserDetails user) {
        if (hasRole(user, com.sep490.slms2026.enums.Role.ROLE_ADMIN)) {
            return com.sep490.slms2026.enums.Role.ROLE_ADMIN.name();
        }
        if (hasRole(user, com.sep490.slms2026.enums.Role.ROLE_OWNER)) {
            return com.sep490.slms2026.enums.Role.ROLE_OWNER.name();
        }
        if (hasRole(user, com.sep490.slms2026.enums.Role.ROLE_MANAGER)) {
            return com.sep490.slms2026.enums.Role.ROLE_MANAGER.name();
        }
        return com.sep490.slms2026.enums.Role.ROLE_TENANT.name();
    }

    /** GET / — danh sách HĐ. Admin/Owner thấy toàn bộ; manager chỉ HĐ phụ trách.
     * {@code status}: DRAFT | AWAITING_ONBOARD | AWAITING_PAYMENT | AWAITING_CONFIRM | ACTIVE | …
     * Alias màn Hồ sơ đón khách: {@code status=RECEPTION} (hoặc ONBOARD) = mọi bước onboard trước ACTIVE.
     */
    @GetMapping
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN','OWNER')")
    public ResponseEntity<java.util.List<TenantContractResponse>> listAll(
            @RequestParam(required = false) String status) {
        CustomUserDetails user = SecurityUtils.requireCurrentUser();
        boolean isAdmin = hasRole(user, com.sep490.slms2026.enums.Role.ROLE_ADMIN);
        boolean isOwner = hasRole(user, com.sep490.slms2026.enums.Role.ROLE_OWNER);
        if (isAdmin || isOwner) {
            return ResponseEntity.ok(tenantOnboardingService.getContractsByStatus(status));
        }
        return ResponseEntity.ok(tenantOnboardingService.getManagedContracts(status));
    }

    /** GET /{id} — xem chi tiết HĐ (admin, host, manager phụ trách, hoặc khách thuê của HĐ đó). */
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN','OWNER','TENANT')")
    public ResponseEntity<TenantContractResponse> get(@PathVariable Long id) {
        CustomUserDetails user = SecurityUtils.requireCurrentUser();
        String role = getHighestRole(user);
        return ResponseEntity.ok(tenantContractDocumentService.getContractForUser(
                id, user.getId(), role));
    }

    /**
     * GET /{id}/available-equipments — thiết bị ACTIVE trong phạm vi HĐ (checkbox chọn bàn giao).
     */
    @GetMapping("/{id}/available-equipments")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<java.util.List<EquipmentItem>> getAvailableEquipments(@PathVariable Long id) {
        propertyAccessService.assertCanManageContract(id);
        TenantContractResponse contract = tenantOnboardingService.getContract(id);
        return ResponseEntity.ok(contract.getAvailableEquipmentList());
    }

    /**
     * POST /{id}/document — trả URL file HĐ đã lưu (ưu tiên draftContractFileUrl).
     * Không render/lưu file mới trên BE.
     */
    @PostMapping("/{id}/document")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<TenantContractDocumentResponse> generateDocument(@PathVariable Long id) {
        propertyAccessService.assertCanManageContract(id);
        return ResponseEntity.ok(tenantContractDocumentService.generateAndStore(id));
    }

    /**
     * POST /{id}/draft-document — render PDF từ template phòng / nguyên căn (chỉ DRAFT).
     * FE nhận file → upload Cloudinary → PUT draftContractFileUrl.
     */
    @PostMapping("/{id}/draft-document")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<byte[]> generateDraftDocument(@PathVariable Long id) {
        propertyAccessService.assertCanManageContract(id);
        CustomUserDetails user = SecurityUtils.requireCurrentUser();
        TenantContractResponse contract = tenantContractDocumentService.getContractForUser(
                id,
                user.getId(),
                getHighestRole(user));
        byte[] pdf = tenantContractDocumentService.renderDraftDocument(id);
        String filename = "DRAFT-" + contract.getContractCode() + ".pdf";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdf);
    }

    /** GET /{id}/document — lấy URL file HĐ (ưu tiên draftContractFileUrl trên Cloudinary). */
    @GetMapping("/{id}/document")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN','OWNER','TENANT')")
    public ResponseEntity<TenantContractDocumentResponse> getDocument(@PathVariable Long id) {
        CustomUserDetails user = SecurityUtils.requireCurrentUser();
        String role = getHighestRole(user);
        return ResponseEntity.ok(tenantContractDocumentService.getDocument(id, user.getId(), role));
    }

    /**
     * GET /{id}/document/download — tải/xem file HĐ đã lưu (PDF ưu tiên; còn hỗ trợ DOCX cũ).
     * FE: fetch → blob → mở tab mới / PDF viewer.
     */
    @GetMapping("/{id}/document/download")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN','OWNER','TENANT')")
    public ResponseEntity<byte[]> downloadDocument(@PathVariable Long id) {
        CustomUserDetails user = SecurityUtils.requireCurrentUser();
        String role = getHighestRole(user);
        TenantContractResponse contract = tenantContractDocumentService.getContractForUser(
                id, user.getId(), role);
        byte[] file = tenantContractDocumentService.downloadContractDocument(id, user.getId(), role);
        String storedUrl = contract.getDraftContractFileUrl() != null
                ? contract.getDraftContractFileUrl()
                : contract.getDocumentUrl();
        boolean isPdf = isPdfFile(storedUrl, file);
        String filename = contract.getContractCode() + (isPdf ? ".pdf" : ".docx");
        MediaType mediaType = isPdf
                ? MediaType.APPLICATION_PDF
                : MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + filename + "\"")
                .contentType(mediaType)
                .body(file);
    }

    private static boolean isPdfFile(String url, byte[] content) {
        if (url != null) {
            String lower = url.toLowerCase();
            int q = lower.indexOf('?');
            if (q >= 0) {
                lower = lower.substring(0, q);
            }
            if (lower.endsWith(".pdf")) {
                return true;
            }
            if (lower.endsWith(".docx")) {
                return false;
            }
        }
        return content != null && content.length >= 4
                && content[0] == '%' && content[1] == 'P' && content[2] == 'D' && content[3] == 'F';
    }

    /** POST /{id}/deposit-payment — tạo link/QR thanh toán cọc onboard qua PayOS. */
    @PostMapping("/{id}/deposit-payment")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<TenantContractResponse> createDepositPayment(@PathVariable Long id) {
        propertyAccessService.assertCanManageContract(id);
        return ResponseEntity.ok(tenantOnboardingService.createDepositPayment(id));
    }

    /** POST /{id}/check-payment — chủ động hỏi PayOS & đồng bộ trạng thái thanh toán. */
    @PostMapping("/{id}/check-payment")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<TenantContractResponse> checkPayment(@PathVariable Long id) {
        propertyAccessService.assertCanManageContract(id);
        return ResponseEntity.ok(tenantOnboardingService.syncPaymentStatus(id));
    }

    /** POST /{id}/send-otp — manager gửi lại OTP của mình (tenant mới là người khởi động gửi cả 2 mã). */
    @PostMapping("/{id}/send-otp")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<Map<String, Object>> sendOtp(@PathVariable Long id) {
        propertyAccessService.assertCanManageContract(id);
        tenantOnboardingService.sendContractConfirmOtp(id);
        return ResponseEntity.ok(Map.of(
                "success", true,
                "message", "Đã gửi lại mã OTP của quản lý"));
    }

    /** POST /{id}/confirm — manager nhập OTP của mình; HĐ ACTIVE khi đủ 2 bên. */
    @PostMapping("/{id}/confirm")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<TenantContractResponse> confirm(
            @PathVariable Long id,
            @Valid @RequestBody ConfirmContractRequest request) {
        propertyAccessService.assertCanManageContract(id);
        return ResponseEntity.ok(tenantOnboardingService.confirmContract(id, request.getOtp()));
    }

    /**
     * GET /managed — hợp đồng manager phụ trách.
     * Không {@code status}: pipeline chờ xử lý (duyệt giá / nháp / pending).
     * {@code ?status=ACTIVE} (hoặc DRAFT, AWAITING_ONBOARD, AWAITING_PAYMENT,
     * AWAITING_CONFIRM, EXPIRED, TERMINATED): lọc theo {@code ContractStatus}.
     * Cũng nhận {@code PriceApprovalStatus} (PENDING_PRICE_APPROVAL, ...).
     */
    @GetMapping("/managed")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<java.util.List<TenantContractResponse>> getManagedContracts(
            @RequestParam(required = false) String status) {
        return ResponseEntity.ok(tenantOnboardingService.getManagedContracts(status));
    }

    /** PUT /{id} — Cập nhật thông tin hợp đồng nháp. */
    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<TenantContractResponse> updateDraftContract(
            @PathVariable Long id,
            @Valid @RequestBody com.sep490.slms2026.dto.request.UpdateDraftContractRequest request) {
        propertyAccessService.assertCanManageContract(id);
        return ResponseEntity.ok(tenantOnboardingService.updateDraftContract(id, request));
    }

    /** POST /{id}/resubmit-approval — chỉnh giá & gửi duyệt lại. */
    @PostMapping("/{id}/resubmit-approval")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<TenantContractResponse> resubmitApproval(
            @PathVariable Long id,
            @Valid @RequestBody com.sep490.slms2026.dto.request.ResubmitApprovalRequest request) {
        propertyAccessService.assertCanManageContract(id);
        return ResponseEntity.ok(tenantOnboardingService.resubmitApproval(id, request));
    }

    /** POST /{id}/cancel — hủy hợp đồng chưa ACTIVE (DRAFT / PENDING). */
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<Void> cancelContract(@PathVariable Long id) {
        propertyAccessService.assertCanManageContract(id);
        tenantOnboardingService.cancelContract(id);
        return ResponseEntity.ok().build();
    }

    /** DELETE /{id} — Xóa cứng hợp đồng (Hard delete). */
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<Void> deleteContract(@PathVariable Long id) {
        propertyAccessService.assertCanManageContract(id);
        tenantOnboardingService.deleteContract(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * POST /{id}/terminate — thanh lý HĐ đang ACTIVE / EXPIRED (trả phòng sớm, vi phạm, thỏa thuận).
     */
    @PostMapping("/{id}/terminate")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<TenantContractResponse> terminateActiveContract(
            @PathVariable Long id,
            @Valid @RequestBody com.sep490.slms2026.dto.request.TerminateContractRequest request) {
        propertyAccessService.assertCanManageContract(id);
        return ResponseEntity.ok(tenantOnboardingService.terminateActiveContract(id, request));
    }

    /**
     * PATCH /{id}/assign-manager — gán manager đón khách / nhận thông báo cho HĐ.
     * Body: { "managerId": "<uuid>" }
     */
    @PatchMapping("/{id}/assign-manager")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<TenantContractResponse> assignManager(
            @PathVariable Long id,
            @Valid @RequestBody com.sep490.slms2026.dto.request.AssignContractManagerRequest request) {
        propertyAccessService.assertCanManageContract(id);
        return ResponseEntity.ok(tenantOnboardingService.assignContractManager(id, request.getManagerId()));
    }

    /**
     * PATCH /{id}/extend — gia hạn hợp đồng đang ACTIVE (dời endDate, có thể kèm giá mới).
     */
    @PatchMapping("/{id}/extend")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public ResponseEntity<TenantContractResponse> extendContract(
            @PathVariable Long id,
            @Valid @RequestBody com.sep490.slms2026.dto.request.ExtendContractRequest request) {
        propertyAccessService.assertCanManageContract(id);
        return ResponseEntity.ok(tenantOnboardingService.extendContract(id, request));
    }
}
