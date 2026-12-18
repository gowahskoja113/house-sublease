package com.sep490.slms2026.service.impl.maintenance;

import com.sep490.slms2026.dto.response.EquipmentResponse;
import com.sep490.slms2026.dto.response.MaintenancePhotoHistoryResponse;
import com.sep490.slms2026.dto.response.MaintenanceRequestResponse;
import com.sep490.slms2026.dto.response.MaintenanceTimelineResponse;
import com.sep490.slms2026.dto.response.OutstandingDamageResponse;
import com.sep490.slms2026.dto.response.TenantInvoiceResponse;
import com.sep490.slms2026.entity.*;
import com.sep490.slms2026.enums.*;
import com.sep490.slms2026.repository.*;
import com.sep490.slms2026.util.EquipmentAssetCalculator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Dựng DTO trả về cho phiếu bảo trì (ảnh, timeline, gợi ý thanh toán, hoá đơn thu khách, snapshot thiết bị).
 * Tách từ {@code MaintenanceServiceImpl}: chỉ đọc dữ liệu, không đổi trạng thái.
 */
@Component
@RequiredArgsConstructor
public class MaintenanceResponseAssembler {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final MaintenanceRequestRepository repository;
    private final MaintenanceTimelineRepository timelineRepository;
    private final MaintenanceImageRepository maintenanceImageRepository;
    private final TenantPendingChargeRepository tenantPendingChargeRepository;
    private final TenantInvoiceRepository tenantInvoiceRepository;
    private final EquipmentRepository equipmentRepository;
    private final UserRepository userRepository;

    public MaintenanceRequestResponse toResponse(MaintenanceRequest req) {
        List<MaintenancePhotoHistoryResponse> photoHistory = loadPhotoHistory(req.getId());
        List<String> before = splitCsv(req.getBeforeImageUrls());
        List<String> after = splitCsv(req.getAfterImageUrls());
        List<String> invoice = splitCsv(req.getInvoiceImageUrls());
        List<String> faultEvidence = loadPhotoUrlsByType(req.getId(), MaintenancePhotoType.FAULT_EVIDENCE);
        List<String> selfRepair = loadPhotoUrlsByType(req.getId(), MaintenancePhotoType.SELF_REPAIR);

        List<String> all = new ArrayList<>();
        all.addAll(before);
        all.addAll(after);
        all.addAll(invoice);
        all.addAll(faultEvidence);
        all.addAll(selfRepair);

        MaintenanceRequestResponse res = MaintenanceRequestResponse.builder()
                .id(req.getId())
                .requestCode("M-" + req.getId())
                .title(req.getTitle())
                .description(req.getDescription())
                .status(req.getStatus())
                .flowType(req.getFlowType())
                .billingHint(resolveBillingHint(req))
                .category(req.getCategory())
                .priority(req.getPriority())
                .resolvedAt(req.getResolvedAt() != null ? req.getResolvedAt() : req.getDoneAt())
                .resolutionNote(req.getResolutionNote())
                .repairDescription(req.getRepairDescription())
                .invoiceVendor(req.getInvoiceVendor())
                .invoiceNumber(req.getInvoiceNumber())
                .invoiceDate(req.getInvoiceDate())
                .invoiceAmount(req.getInvoiceAmount())
                .previousRequestId(req.getPreviousRequestId())
                .damageCause(req.getDamageCause())
                .faultReason(req.getFaultReason())
                .faultResolutionPath(req.getFaultResolutionPath())
                .selfRepairDeadline(req.getSelfRepairDeadline())
                .estimatedDamageAmount(req.getEstimatedDamageAmount())
                .adminReviewedAt(req.getAdminReviewedAt())
                .adminReviewedBy(req.getAdminReviewedBy())
                .adminApproved(req.getAdminApproved())
                .adminReviewNote(req.getAdminReviewNote())
                .chargeInvoiceId(req.getChargeInvoiceId())
                .companyAbsorbedFault(req.isCompanyAbsorbedFault())
                .companyAbsorbedNote(req.getCompanyAbsorbedNote())
                .expectedReturnAt(req.getExpectedReturnAt())
                .equipmentReplacementFlagged(req.isEquipmentReplacementFlagged())
                .beforeImages(before)
                .afterImages(after)
                .invoiceImages(invoice)
                .faultEvidenceImages(faultEvidence)
                .selfRepairImages(selfRepair)
                .images(all)
                .photoHistory(photoHistory)
                .acknowledgedAt(req.getAcknowledgedAt())
                .visitAppointmentAt(req.getVisitAppointmentAt())
                .visitArrivalConfirmedAt(req.getVisitArrivalConfirmedAt())
                .repairAppointmentAt(req.getRepairAppointmentAt())
                .repairStartedAt(req.getRepairStartedAt())
                .qrScanRequiredToProcess(req.getEquipmentId() != null
                        && req.getVisitAppointmentAt() != null
                        && req.getVisitArrivalConfirmedAt() == null)
                .createdAt(req.getCreatedAt())
                .updatedAt(req.getUpdatedAt())
                .build();

        if (req.getTenant() != null && req.getTenant().getUser() != null) {
            res.setTenantId(req.getTenant().getUser().getId());
            res.setTenantName(req.getTenant().getUser().getFullName());
            res.setTenantPhone(req.getTenant().getUser().getPhoneNumber());
        }
        if (req.getRoom() != null) {
            res.setRoomId(req.getRoom().getId());
            res.setRoomName(req.getRoom().getRoomNumber());
        } else if (req.getProperty() != null) {
            // Nguyên căn: không có room — dùng tên căn để FE list/detail hiển thị
            res.setRoomId(null);
            res.setRoomName(req.getProperty().getPropertyName());
        }
        if (req.getProperty() != null) {
            res.setPropertyId(req.getProperty().getId());
            res.setPropertyName(req.getProperty().getPropertyName());
            if (req.getProperty().getOperationManagerId() != null) {
                res.setAssignedManagerId(req.getProperty().getOperationManagerId());
                userRepository.findById(req.getProperty().getOperationManagerId()).ifPresent(manager ->
                        res.setAssignedManagerName(manager.getFullName()));
            }
        }
        if (req.getEquipmentId() != null) {
            equipmentRepository.findById(req.getEquipmentId()).ifPresent(eq -> {
                res.setEquipmentId(eq.getId());
                String name = eq.getEquipmentName() != null && !eq.getEquipmentName().isBlank()
                        ? eq.getEquipmentName()
                        : (eq.getCatalog() != null ? eq.getCatalog().getName() : null);
                res.setEquipmentName(name);
                res.setEquipment(toEquipmentSnapshot(eq));
                if (eq.getRoom() != null && req.getRoom() == null) {
                    res.setRoomId(eq.getRoom().getId());
                    res.setRoomName(eq.getRoom().getRoomNumber());
                }
            });
        }
        if (req.getAdminReviewedBy() != null) {
            userRepository.findById(req.getAdminReviewedBy()).ifPresent(admin ->
                    res.setAdminReviewedByName(admin.getFullName()));
        }

        attachIssuedInvoiceIfPending(req, res);

        List<MaintenanceTimeline> timelines = timelineRepository.findByMaintenanceRequestIdOrderByChangedAtAsc(req.getId());
        res.setTimeline(timelines.stream().map(t -> MaintenanceTimelineResponse.builder()
                .oldStatus(t.getOldStatus() != null ? t.getOldStatus().name() : null)
                .newStatus(t.getNewStatus() != null ? t.getNewStatus().name() : null)
                .note(t.getNote())
                .changedBy(t.getChangedBy() != null ? t.getChangedBy().toString() : null)
                .changedByName(t.getChangedByName())
                .changedAt(t.getChangedAt())
                .build()).collect(Collectors.toList()));

        return res;
    }

    /**
     * Khi billingHint = TENANT_CHARGE_PENDING và hoá đơn chưa thanh toán,
     * luôn trả issuedInvoice trên GET (không chỉ ngay sau complete()).
     */
    private void attachIssuedInvoiceIfPending(MaintenanceRequest req, MaintenanceRequestResponse res) {
        List<TenantPendingCharge> charges =
                tenantPendingChargeRepository.findByMaintenanceRequestIdWithInvoice(req.getId());
        applyTenantChargeStatus(charges, res);
        for (TenantPendingCharge charge : charges) {
            TenantInvoice invoice = charge.getInvoice();
            if (invoice == null) {
                continue;
            }
            if (invoice.getStatus() == TenantInvoiceStatus.PAID
                    || invoice.getStatus() == TenantInvoiceStatus.CANCELLED) {
                continue;
            }
            res.setIssuedInvoice(TenantInvoiceResponse.builder()
                    .id(invoice.getId())
                    .code(invoice.getCode())
                    .type(invoice.getInvoiceType() != null ? invoice.getInvoiceType().name() : null)
                    .propertyName(invoice.getPropertyName())
                    .roomNumber(invoice.getRoomNumber())
                    .month(invoice.getBillingMonth())
                    .year(invoice.getBillingYear())
                    .billingPeriod(invoice.getBillingPeriod())
                    .totalAmount(invoice.getTotalAmount())
                    .lateFee(invoice.getLateFee())
                    .grandTotal(invoice.getGrandTotal())
                    .status(invoice.getStatus() != null ? invoice.getStatus().name() : null)
                    .dueDate(invoice.getDueDate())
                    .createdAt(invoice.getCreatedAt())
                    .paidAt(invoice.getPaidAt())
                    .payosCheckoutUrl(invoice.getPayosCheckoutUrl())
                    .payosQrCode(invoice.getPayosQrCode())
                    .payosOrderCode(invoice.getPayosOrderCode())
                    .build());
            return;
        }
    }

    /** Gộp các hoá đơn MAINTENANCE (bỏ CANCELLED) của phiếu: còn nợ → UNPAID/OVERDUE, trả hết → PAID. */
    private static void applyTenantChargeStatus(List<TenantPendingCharge> charges, MaintenanceRequestResponse res) {
        LocalDate today = LocalDate.now(VN_ZONE);
        boolean any = false;
        boolean unpaid = false;
        boolean overdue = false;
        LocalDateTime lastPaidAt = null;
        Set<Long> seen = new HashSet<>();
        for (TenantPendingCharge charge : charges) {
            TenantInvoice invoice = charge.getInvoice();
            if (invoice == null || !seen.add(invoice.getId())
                    || invoice.getStatus() == TenantInvoiceStatus.CANCELLED) {
                continue;
            }
            any = true;
            if (invoice.getStatus() == TenantInvoiceStatus.PAID) {
                if (invoice.getPaidAt() != null && (lastPaidAt == null || invoice.getPaidAt().isAfter(lastPaidAt))) {
                    lastPaidAt = invoice.getPaidAt();
                }
                continue;
            }
            unpaid = true;
            if (invoice.getStatus() == TenantInvoiceStatus.OVERDUE
                    || (invoice.getDueDate() != null && invoice.getDueDate().isBefore(today))) {
                overdue = true;
            }
        }
        if (!any) {
            res.setTenantChargeStatus(MaintenanceTenantChargeStatus.NONE);
        } else if (overdue) {
            res.setTenantChargeStatus(MaintenanceTenantChargeStatus.OVERDUE);
        } else if (unpaid) {
            res.setTenantChargeStatus(MaintenanceTenantChargeStatus.UNPAID);
        } else {
            res.setTenantChargeStatus(MaintenanceTenantChargeStatus.PAID);
            res.setTenantChargePaidAt(lastPaidAt);
        }
    }

    public static List<String> splitCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toList());
    }

    /** Snapshot nhẹ cho list/detail phiếu — không gọi EquipmentService (tránh N+1 nặng). */
    private EquipmentResponse toEquipmentSnapshot(Equipment eq) {
        int remainingMonths = EquipmentAssetCalculator.remainingWarrantyMonths(eq);
        return EquipmentResponse.builder()
                .id(eq.getId())
                .propertyId(eq.getProperty() != null ? eq.getProperty().getId() : null)
                .roomId(eq.getRoom() != null ? eq.getRoom().getId() : null)
                .roomName(eq.getRoom() != null ? eq.getRoom().getRoomNumber() : null)
                .roomNumber(eq.getRoom() != null ? eq.getRoom().getRoomNumber() : null)
                .catalogId(eq.getCatalog() != null ? eq.getCatalog().getId() : null)
                .catalogName(eq.getCatalog() != null ? eq.getCatalog().getName() : null)
                .status(eq.getStatus())
                .price(eq.getPrice())
                .equipmentName(eq.getEquipmentName())
                .category(eq.getEquipmentCategory())
                .qrCode(eq.getQrCode())
                .installationDate(eq.getInstallationDate())
                .purchasedAt(EquipmentAssetCalculator.purchasedAt(eq))
                .warrantyExpiredDate(eq.getWarrantyExpiredDate())
                .maintenanceCount(resolveEquipmentMaintenanceCount(eq))
                .lastMaintenanceDate(eq.getLastMaintenanceDate())
                .warrantyMonths(eq.getWarrantyMonths())
                .warrantyStartDate(eq.getWarrantyStartDate())
                .warrantyEndDate(eq.getWarrantyEndDate())
                .penaltyFee(eq.getPenaltyFee())
                .remainingDepreciationAmount(
                        EquipmentAssetCalculator.remainingDepreciationAmount(eq, remainingMonths))
                .remainingWarrantyMonths(remainingMonths)
                .remainingWarrantyYears(EquipmentAssetCalculator.remainingWarrantyYears(remainingMonths))
                .remainingWarrantyLabel(EquipmentAssetCalculator.remainingWarrantyLabel(remainingMonths))
                .build();
    }

    private int resolveEquipmentMaintenanceCount(Equipment eq) {
        return (int) repository.countCompletedByEquipmentId(eq.getId());
    }

    public List<String> loadPhotoUrlsByType(Long requestId, MaintenancePhotoType type) {
        return maintenanceImageRepository.findByMaintenanceRequestIdOrderByCreatedAtAsc(requestId)
                .stream()
                .filter(img -> img.getType() == type)
                .map(MaintenanceImage::getImageUrl)
                .collect(Collectors.toList());
    }

    private List<MaintenancePhotoHistoryResponse> loadPhotoHistory(Long requestId) {
        return maintenanceImageRepository.findByMaintenanceRequestIdOrderByCreatedAtAsc(requestId)
                .stream()
                .map(img -> MaintenancePhotoHistoryResponse.builder()
                        .type(img.getType())
                        .url(img.getImageUrl())
                        .createdAt(img.getCreatedAt())
                        .build())
                .collect(Collectors.toList());
    }

    private MaintenanceBillingHint resolveBillingHint(MaintenanceRequest req) {
        if (req.getStatus() == MaintenanceStatus.OUTSTANDING_DAMAGE) {
            return MaintenanceBillingHint.DEPOSIT_DEDUCTION_PENDING;
        }
        if (req.getStatus() == MaintenanceStatus.WAITING_PAYMENT) {
            return MaintenanceBillingHint.TENANT_CHARGE_PENDING;
        }
        if (req.isCompanyAbsorbedFault() && req.getStatus() == MaintenanceStatus.CLOSED) {
            return MaintenanceBillingHint.HOST_PAID;
        }
        if (req.getStatus() == MaintenanceStatus.CLOSED
                && hasMaintenanceCharge(req.getId())
                && !isTenantChargeInvoicePaid(req)) {
            return MaintenanceBillingHint.TENANT_CHARGE_PENDING;
        }
        if (req.getStatus() == MaintenanceStatus.CLOSED && req.getFlowType() == MaintenanceFlowType.NORMAL_WEAR) {
            return MaintenanceBillingHint.HOST_PAID;
        }
        if (req.getFlowType() == MaintenanceFlowType.TENANT_FAULT
                && req.getFaultResolutionPath() == FaultResolutionPath.TENANT_SELF_REPAIR
                && req.getStatus() == MaintenanceStatus.PENDING_TENANT_REPAIR) {
            return MaintenanceBillingHint.DEPOSIT_DEDUCTION_PENDING;
        }
        return MaintenanceBillingHint.NONE;
    }

    private boolean hasMaintenanceCharge(Long requestId) {
        return !tenantPendingChargeRepository
                .findByMaintenanceRequestIdOrderByCreatedAtDesc(requestId)
                .isEmpty();
    }

    public OutstandingDamageResponse toOutstandingDamageResponse(OutstandingDamageRecord r) {
        return OutstandingDamageResponse.builder()
                .id(r.getId())
                .maintenanceRequestId(r.getMaintenanceRequestId())
                .tenantContractId(r.getTenantContractId())
                .equipmentId(r.getEquipmentId())
                .label(r.getLabel())
                .estimatedAmount(r.getEstimatedAmount())
                .note(r.getNote())
                .photos(r.getPhotos())
                .createdAt(r.getCreatedAt())
                .build();
    }

    private boolean isTenantChargeInvoicePaid(MaintenanceRequest req) {
        if (req.getChargeInvoiceId() == null) {
            return false;
        }
        return tenantInvoiceRepository.findById(req.getChargeInvoiceId())
                .map(inv -> inv.getStatus() == TenantInvoiceStatus.PAID)
                .orElse(false);
    }
}
