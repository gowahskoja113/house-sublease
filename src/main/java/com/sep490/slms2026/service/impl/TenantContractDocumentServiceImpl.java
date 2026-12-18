package com.sep490.slms2026.service.impl;

import com.sep490.slms2026.config.ContractDocumentUploadProperties;
import com.sep490.slms2026.config.ContractLessorProperties;
import com.sep490.slms2026.dto.response.TenantContractDocumentResponse;
import com.sep490.slms2026.dto.response.HouseholdMemberResponse;
import com.sep490.slms2026.dto.response.TenantContractResponse;
import com.sep490.slms2026.entity.HouseholdMember;
import com.sep490.slms2026.entity.Property;
import com.sep490.slms2026.entity.Room;
import com.sep490.slms2026.entity.Tenant;
import com.sep490.slms2026.entity.TenantContract;
import com.sep490.slms2026.entity.User;
import com.sep490.slms2026.entity.Zone;
import com.sep490.slms2026.enums.ContractStatus;
import com.sep490.slms2026.enums.PaymentStatus;
import com.sep490.slms2026.enums.Role;
import com.sep490.slms2026.exception.BusinessException;
import com.sep490.slms2026.exception.ResourceNotFoundException;
import com.sep490.slms2026.repository.TenantContractRepository;
import com.sep490.slms2026.service.ContractEquipmentService;
import com.sep490.slms2026.service.PricingConfigService;
import com.sep490.slms2026.service.TenantContractDocumentService;
import com.sep490.slms2026.service.TenantOnboardingService;
import com.sep490.slms2026.util.AnnualCalendarEscalation;
import com.sep490.slms2026.util.ContractTemplateConstants;
import com.sep490.slms2026.util.DocxTemplateRenderer;
import com.sep490.slms2026.util.DocxToPdfConverter;
import com.sep490.slms2026.util.RentEscalationSupport;
import com.sep490.slms2026.util.TenantContractPaymentAmounts;
import com.sep490.slms2026.util.PaymentBreakdownBuilder;
import com.sep490.slms2026.util.TenantContractStatusHelper;
import com.sep490.slms2026.util.VietnameseNumberToWords;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import com.sep490.slms2026.dto.response.TenantContractDetailResponse.EquipmentItem;

@Service
@RequiredArgsConstructor
public class TenantContractDocumentServiceImpl implements TenantContractDocumentService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DATETIME_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final NumberFormat VND = NumberFormat.getInstance(new Locale("vi", "VN"));

    private final TenantContractRepository tenantContractRepository;
    private final ContractDocumentUploadProperties uploadProperties;
    private final ContractLessorProperties lessorProperties;
    private final ContractEquipmentService contractEquipmentService;
    private final TenantOnboardingService tenantOnboardingService;
    private final PricingConfigService pricingConfigService;

    @Override
    @Transactional(readOnly = true)
    public TenantContractDocumentResponse generateAndStore(Long contractId) {
        com.sep490.slms2026.security.CustomUserDetails user = com.sep490.slms2026.security.SecurityUtils.requireCurrentUser();
        String role = user.getAuthorities().stream().anyMatch(a -> Role.ROLE_ADMIN.name().equals(a.getAuthority())) ? Role.ROLE_ADMIN.name() : Role.ROLE_MANAGER.name();
        return getDocument(contractId, user.getId(), role);
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] renderDraftDocument(Long contractId) {
        TenantContract contract = loadAndSync(contractId);
        assertCanGenerateDraft(contract);
        // Nội thất đã gắn lúc createDraft — chỉ đọc để render PDF, không re-resolve
        // (tránh duplicate key trên tenant_contract_equipment do clear+add cùng equipment_id)
        return renderPdf(contract);
    }

    @Override
    @Transactional(readOnly = true)
    public TenantContractDocumentResponse getDocument(Long contractId, UUID userId, String roleName) {
        TenantContract contract = loadAndSync(contractId);
        assertCanView(contract, userId, roleName);
        if (resolveContractFileUrl(contract) == null) {
            throw new BusinessException(
                    "Hợp đồng chưa có file — gọi POST .../draft-document, upload Cloudinary, rồi PUT draftContractFileUrl");
        }
        return toDocumentResponse(contract);
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] downloadContractDocument(Long contractId, UUID userId, String roleName) {
        TenantContract contract = loadAndSync(contractId);
        assertCanView(contract, userId, roleName);
        String url = resolveContractFileUrl(contract);
        if (url == null || url.isBlank()) {
            throw new BusinessException(
                    "Hợp đồng chưa có file — gọi POST .../draft-document, upload Cloudinary, rồi PUT draftContractFileUrl");
        }
        try {
            return fetchContractFileBytes(url);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException("Không tải được file hợp đồng: " + ex.getMessage());
        } catch (IOException | IllegalArgumentException ex) {
            throw new BusinessException("Không tải được file hợp đồng: " + ex.getMessage());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public TenantContractResponse getContractForUser(Long contractId, UUID userId, String roleName) {
        TenantContract contract = loadAndSync(contractId);
        assertCanView(contract, userId, roleName);
        return toContractResponse(contract);
    }

    @Override
    @Transactional
    public List<TenantContractResponse> listContractsForTenant(UUID tenantUserId) {
        List<TenantContract> contracts = tenantContractRepository.findByTenantId(tenantUserId);
        for (TenantContract contract : contracts) {
            tenantOnboardingService.syncExpiredIfNeeded(contract);
        }
        return contracts.stream().map(this::toContractResponse).toList();
    }

    private TenantContract loadAndSync(Long contractId) {
        TenantContract contract = tenantContractRepository.findById(contractId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy hợp đồng ID: " + contractId));
        tenantOnboardingService.syncExpiredIfNeeded(contract);
        return contract;
    }

    private void assertCanGenerateDraft(TenantContract contract) {
        if (contract.getStatus() != ContractStatus.DRAFT
                && contract.getStatus() != ContractStatus.AWAITING_ONBOARD) {
            throw new BusinessException(
                    "Chỉ xuất file nháp khi hợp đồng đang DRAFT hoặc AWAITING_ONBOARD");
        }
    }

    private void assertCanView(TenantContract contract, UUID userId, String roleName) {
        Role role = Role.valueOf(roleName);
        if (role == Role.ROLE_ADMIN) {
            return;
        }
        if (role == Role.ROLE_OWNER) {
            return;
        }
        if (role == Role.ROLE_MANAGER) {
            UUID opManagerId = contract.getProperty() != null
                    ? contract.getProperty().getOperationManagerId() : null;
            if (opManagerId == null || !opManagerId.equals(userId)) {
                throw new AccessDeniedException("Bạn không quản lý toà nhà của hợp đồng này");
            }
            return;
        }
        if (role == Role.ROLE_TENANT) {
            if (contract.getTenant() == null || !contract.getTenant().getId().equals(userId)) {
                throw new AccessDeniedException("Bạn không có quyền xem hợp đồng này");
            }
            return;
        }
        throw new AccessDeniedException("Bạn không có quyền xem hợp đồng này");
    }

    /**
     * Fill template Word (phòng / nguyên căn) rồi convert sang PDF.
     */
    private byte[] renderPdf(TenantContract contract) {
        Map<String, String> vars = buildVariables(contract);
        String templateClasspath = resolveTemplateClasspath(contract);
        try (InputStream in = new ClassPathResource(templateClasspath).getInputStream()) {
            byte[] docx = DocxTemplateRenderer.render(in, vars);
            return DocxToPdfConverter.convert(docx);
        } catch (IOException ex) {
            throw new BusinessException("Không tạo được PDF hợp đồng: " + ex.getMessage());
        } catch (RuntimeException ex) {
            throw new BusinessException(
                    "Không tạo được PDF hợp đồng (HĐ " + contract.getContractCode() + "): " + ex.getMessage());
        }
    }

    private String resolveTemplateClasspath(TenantContract contract) {
        if (contract.getRoom() != null) {
            return uploadProperties.getRoomTemplateClasspath();
        }
        return uploadProperties.getWholeHouseTemplateClasspath();
    }

    private static String resolveContractFileUrl(TenantContract contract) {
        if (contract.getDraftContractFileUrl() != null && !contract.getDraftContractFileUrl().isBlank()) {
            return contract.getDraftContractFileUrl();
        }
        return contract.getDocumentUrl();
    }

    private byte[] fetchContractFileBytes(String url) throws IOException, InterruptedException {
        String marker = "/uploads/contracts/";
        int localIdx = url.indexOf(marker);
        if (localIdx >= 0) {
            String relative = url.substring(localIdx + marker.length());
            Path file = Path.of(uploadProperties.getDir()).toAbsolutePath().normalize().resolve(relative);
            if (Files.isRegularFile(file)) {
                return Files.readAllBytes(file);
            }
        }

        final URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("URL file hợp đồng không hợp lệ: " + url);
        }
        if (uri.getScheme() == null || uri.getHost() == null) {
            throw new BusinessException("URL file hợp đồng không hợp lệ: " + url);
        }

        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        HttpRequest request = HttpRequest.newBuilder(uri).GET().build();
        HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() >= 400) {
            throw new BusinessException("Không tải được file hợp đồng từ storage: HTTP " + response.statusCode());
        }
        byte[] body = response.body();
        if (body == null || body.length == 0) {
            throw new BusinessException("File hợp đồng trống hoặc không tồn tại");
        }
        return body;
    }

    /**
     * Map biến template. Phần I. BÊN CHO THUÊ in sẵn trong file Word — không map lessor* ở đây.
     */
    private Map<String, String> buildVariables(TenantContract contract) {
        Tenant tenant = contract.getTenant();
        User tenantUser = tenant != null ? tenant.getUser() : null;
        Property property = contract.getProperty();
        Room room = contract.getRoom();
        Zone zone = property.getZone();

        LocalDate signDate = contract.getDocumentGeneratedAt() != null
                ? contract.getDocumentGeneratedAt().toLocalDate()
                : (contract.getExpectedReceptionDate() != null ? contract.getExpectedReceptionDate()
                : (contract.getPaidAt() != null ? contract.getPaidAt().toLocalDate() : LocalDate.now()));

        Map<String, String> vars = new HashMap<>();
        vars.put("contractCode", contract.getContractCode());
        vars.put("signPlace", lessorProperties.getSignPlace());
        vars.put("signDay", String.valueOf(signDate.getDayOfMonth()));
        vars.put("signMonth", String.valueOf(signDate.getMonthValue()));
        vars.put("signYear", String.valueOf(signDate.getYear()));

        vars.put("tenantFullName", tenantUser != null
                ? nullToEmpty(tenantUser.getFullName()) : nullToEmpty(contract.getDraftTenantName()));
        vars.put("tenantCccd", tenant != null
                ? nullToEmpty(tenant.getCccd()) : nullToEmpty(contract.getDraftTenantCccd()));
        vars.put("tenantPhone", tenantUser != null
                ? nullToEmpty(tenantUser.getPhoneNumber()) : nullToEmpty(contract.getDraftTenantPhone()));
        vars.put("tenantDob", formatDate(tenant != null && tenant.getDateOfBirth() != null
                ? tenant.getDateOfBirth() : contract.getDraftTenantDob()));
        vars.put("tenantCccdIssueDate", formatDate(tenant != null && tenant.getCccdIssueDate() != null
                ? tenant.getCccdIssueDate() : contract.getDraftTenantCccdIssueDate()));
        vars.put("tenantCccdIssuePlace", tenant != null
                ? nullToEmpty(tenant.getCccdIssuePlace()) : nullToEmpty(contract.getDraftTenantCccdIssuePlace()));
        vars.put("tenantAddress", tenant != null
                ? nullToEmpty(tenant.getPermanentAddress()) : nullToEmpty(contract.getDraftTenantAddress()));
        vars.put("tenantEmail", "");

        vars.put("propertyName", property.getPropertyName());
        vars.put("propertyAddress", property.getAddress());
        vars.put("propertyType", Boolean.TRUE.equals(property.getWholeHouse())
                ? ContractTemplateConstants.PROPERTY_TYPE_WHOLE_HOUSE
                : ContractTemplateConstants.PROPERTY_TYPE_ROOM);
        vars.put("zoneName", zone != null ? nullToEmpty(zone.getName()) : "");
        vars.put("roomNumber", room != null ? room.getRoomNumber() : "—");
        vars.put("rentalUnit", formatRentalUnit(property, room));
        vars.put("areaSize", property.getAreaSize() != null ? String.valueOf(property.getAreaSize()) : "");
        vars.put("totalFloor", property.getTotalFloor() != null ? String.valueOf(property.getTotalFloor()) : "");
        vars.put("propertyDescription", nullToEmpty(property.getDescriptions()));

        vars.put("rentAmount", formatMoney(contract.getRentAmount()));
        vars.put("rentAmountInWords", VietnameseNumberToWords.convert(contract.getRentAmount()));
        vars.put("deposit", formatMoney(contract.getDeposit()));
        vars.put("depositInWords", VietnameseNumberToWords.convert(contract.getDeposit()));
        vars.put("depositMonths", contract.getDepositMonths() != null
                ? String.valueOf(contract.getDepositMonths()) : "");
        vars.put("rentEscalationPercent", contract.getRentEscalationPercent() != null
                ? contract.getRentEscalationPercent().stripTrailingZeros().toPlainString() : "0");
        vars.put("rentEscalationType", contract.getRentEscalationType() != null
                ? contract.getRentEscalationType().name() : "NONE");
        vars.put("rentEscalationClause", RentEscalationSupport.clauseText(contract));

        vars.put("serviceFee", formatMoney(property.getServiceFee()));
        vars.put("electricityUnitPrice", formatMoney(property.getElectricityUnitPrice()));
        vars.put("waterUnitPrice", formatMoney(property.getWaterUnitPrice()));
        vars.put("paymentMethod", ContractTemplateConstants.PAYMENT_METHOD);
        vars.put("paidAt", contract.getPaidAt() != null
                ? contract.getPaidAt().format(DATETIME_FMT) : "");

        vars.put("startDate", formatDate(contract.getStartDate()));
        vars.put("endDate", formatDate(contract.getEndDate()));
        vars.put("moveInDate", formatDate(contract.getMoveInDate()));
        vars.put("leaseDurationMonths", leaseMonths(contract.getStartDate(), contract.getEndDate()));

        vars.put("initialElectricReading", formatDecimal(contract.getInitialElectricReading()));
        vars.put("initialWaterReading", formatDecimal(contract.getInitialWaterReading()));
        vars.put("roomConditionNote", nullToEmpty(contract.getRoomConditionNote()));
        String equipmentSnapshot = contractEquipmentService.resolveEquipmentSnapshot(contract);
        vars.put("equipmentSnapshot", equipmentSnapshot.isBlank() ? "Không có." : equipmentSnapshot);
        vars.put("householdMembers", formatHouseholdMembers(contract.getHouseholdMembers()));

        return vars;
    }

    private static String formatHouseholdMembers(List<HouseholdMember> members) {
        if (members == null || members.isEmpty()) {
            return "Không có thành viên ở cùng.\n\n";
        }
        StringBuilder sb = new StringBuilder();
        int index = 1;
        for (HouseholdMember m : members) {
            if (index > 1) {
                sb.append("\n");
            }
            sb.append(index++).append(". ")
                    .append(nullToEmpty(m.getFullName()))
                    .append(" | Quan hệ: ").append(nullToEmpty(m.getRelation()))
                    .append(" | CCCD: ").append(nullToEmpty(m.getCccd()))
                    .append(" | SĐT: ").append(nullToEmpty(m.getPhone()))
                    .append(" | Ngày sinh: ").append(formatDate(m.getDateOfBirth()));
        }
        return sb.append("\n\n").toString();
    }

    private TenantContractDocumentResponse toDocumentResponse(TenantContract contract) {
        return TenantContractDocumentResponse.builder()
                .contractId(contract.getId())
                .contractCode(contract.getContractCode())
                .documentUrl(resolveContractFileUrl(contract))
                .documentGeneratedAt(contract.getDocumentGeneratedAt())
                .effective(TenantContractStatusHelper.isEffective(contract.getStatus(), contract.getEndDate()))
                .effectiveLabel(TenantContractStatusHelper.effectiveLabel(
                        contract.getStatus(), contract.getEndDate()))
                .build();
    }

    private TenantContractResponse toContractResponse(TenantContract c) {
        Tenant tenant = c.getTenant();
        User tenantUser = tenant != null ? tenant.getUser() : null;
        Room room = c.getRoom();
        Property property = c.getProperty();

        String type = (room == null) ? "WHOLE_HOUSE" : "ROOM";
        String propertyNameStr = property.getPropertyName();

        List<EquipmentItem> equipmentList = contractEquipmentService.mapSelectedToItems(c);
        List<EquipmentItem> availableEquipmentList = contractEquipmentService.mapAvailableToItems(
                property.getId(), room != null ? room.getId() : null);
        List<Long> selectedEquipmentIds = contractEquipmentService.getSelectedIds(c);
        List<Long> selectedExistingIds = contractEquipmentService.getSelectedExistingIds(c);
        List<Long> selectedAddedIds = contractEquipmentService.getSelectedAddedIds(c);

        return TenantContractResponse.builder()
                .id(c.getId())
                .propertyId(property.getId())
                .roomId(room != null ? room.getId() : null)
                .roomNumber(room != null ? room.getRoomNumber() : null)
                .tenantUserId(tenant != null ? tenant.getId() : null)
                .tenantFullName(tenantUser != null ? tenantUser.getFullName() : c.getDraftTenantName())
                .tenantPhone(tenantUser != null ? tenantUser.getPhoneNumber() : c.getDraftTenantPhone())
                .tenantCccd(tenant != null ? tenant.getCccd() : c.getDraftTenantCccd())
                .tenantDateOfBirth(tenant != null ? tenant.getDateOfBirth() : c.getDraftTenantDob())
                .tenantCccdIssueDate(tenant != null ? tenant.getCccdIssueDate() : c.getDraftTenantCccdIssueDate())
                .tenantCccdIssuePlace(tenant != null ? tenant.getCccdIssuePlace() : c.getDraftTenantCccdIssuePlace())
                .tenantPermanentAddress(tenant != null ? tenant.getPermanentAddress() : c.getDraftTenantAddress())
                .contractCode(c.getContractCode())
                .rentAmount(c.getRentAmount())
                .rentEscalationType(c.getRentEscalationType() != null ? c.getRentEscalationType().name() : null)
                .rentEscalationPercent(c.getRentEscalationPercent())
                .nextEscalationDate(AnnualCalendarEscalation.nextEscalationDate(
                        c, pricingConfigService.current().getEscalationGraceMonths(), LocalDate.now()))
                .nextEscalationAmount(AnnualCalendarEscalation.nextEscalationAmount(
                        c, pricingConfigService.current().getEscalationGraceMonths(), LocalDate.now()))
                .deposit(c.getDeposit())
                .initialPaymentAmount(TenantContractPaymentAmounts.resolveInitialPaymentAmount(c))
                .depositPaymentBreakdown(PaymentBreakdownBuilder.forDepositOnboard(c))
                .firstRentPaymentBreakdown(PaymentBreakdownBuilder.forFirstRentPreview(c))
                .moveInDate(c.getMoveInDate())
                .startDate(c.getStartDate())
                .endDate(c.getEndDate())
                .status(c.getStatus())
                .statusLabel(c.getStatus() != null ? c.getStatus().displayLabelVi() : null)
                .effective(TenantContractStatusHelper.isEffective(c.getStatus(), c.getEndDate()))
                .effectiveLabel(TenantContractStatusHelper.effectiveLabel(c.getStatus(), c.getEndDate()))
                .equipmentSnapshot(c.getEquipmentSnapshot())
                .depositMonths(c.getDepositMonths())
                .initialElectricReading(c.getInitialElectricReading())
                .initialWaterReading(c.getInitialWaterReading())
                .electricMeterImageUrl(c.getElectricMeterImageUrl())
                .electricMeterCapturedAt(c.getElectricMeterCapturedAt())
                .waterMeterImageUrl(c.getWaterMeterImageUrl())
                .waterMeterCapturedAt(c.getWaterMeterCapturedAt())
                .roomConditionUrls(c.getRoomConditionPhotos() == null ? List.of()
                        : c.getRoomConditionPhotos().stream()
                        .map(com.sep490.slms2026.entity.ContractEvidencePhoto::getImageUrl)
                        .filter(u -> u != null && !u.isBlank())
                        .toList())
                .roomConditionPhotos(c.getRoomConditionPhotos() == null ? List.of()
                        : c.getRoomConditionPhotos().stream()
                        .map(p -> com.sep490.slms2026.dto.response.ContractEvidencePhotoResponse.builder()
                                .url(p.getImageUrl())
                                .capturedAt(p.getCapturedAt())
                                .build())
                        .toList())
                .roomConditionNote(c.getRoomConditionNote())
                .paymentStatus(c.getPaymentStatus())
                .payosOrderCode(c.getPayosOrderCode())
                .depositPaidAt(c.getPaidAt() != null ? c.getPaidAt() : c.getDepositCashManagerConfirmedAt())
                .depositMethod(c.getPayosOrderCode() != null ? "PAYOS" : (c.getDepositCashManagerConfirmedAt() != null || c.getDepositCashTenantConfirmedAt() != null ? "CASH" : null))
                .activatedAt(c.getActivatedAt())
                .tenantOtpVerifiedAt(c.getTenantOtpVerifiedAt())
                .managerOtpVerifiedAt(c.getManagerOtpVerifiedAt())
                .confirmRequestedAt(c.getConfirmRequestedAt())
                .documentUrl(resolveContractFileUrl(c))
                .documentGeneratedAt(c.getDocumentGeneratedAt())
                .type(type)
                .lessorName("Ban Quản Lý") // fallback or get from property if possible
                .lessorPhone("")
                .lesseeName(tenantUser != null ? tenantUser.getFullName() : c.getDraftTenantName())
                .lesseeCccd(tenant != null ? tenant.getCccd() : c.getDraftTenantCccd())
                .lesseePhone(tenantUser != null ? tenantUser.getPhoneNumber() : c.getDraftTenantPhone())
                .propertyName(propertyNameStr)
                .notes(c.getRoomConditionNote())
                .signedAt(c.getDocumentGeneratedAt() != null ? c.getDocumentGeneratedAt() : c.getPaidAt())
                .terminatedAt(c.getTerminatedAt())
                .terminationReason(c.getTerminationReason())
                .terminationType(c.getTerminationType() != null ? c.getTerminationType().name() : null)
                .pdfUrl(resolveContractFileUrl(c))
                .equipmentList(equipmentList)
                .availableEquipmentList(availableEquipmentList)
                .selectedEquipmentIds(selectedEquipmentIds)
                .selectedExistingIds(selectedExistingIds)
                .selectedAddedIds(selectedAddedIds)
                .draftContractFileUrl(c.getDraftContractFileUrl())
                .contractFileAvailable(resolveContractFileUrl(c) != null)
                .expectedReceptionDate(c.getExpectedReceptionDate())
                .assignedManagerId(c.getAssignedManager() != null ? c.getAssignedManager().getId() : null)
                .assignedManagerName(c.getAssignedManager() != null ? c.getAssignedManager().getFullName() : null)
                .onboardedByManagerId(c.getOnboardedByManager() != null ? c.getOnboardedByManager().getId() : null)
                .onboardedByManagerName(c.getOnboardedByManager() != null ? c.getOnboardedByManager().getFullName() : null)
                .onboardedByManagerPhone(c.getOnboardedByManager() != null ? c.getOnboardedByManager().getPhoneNumber() : null)
                .onboardedAt(c.getOnboardedAt())
                .householdMembers(c.getHouseholdMembers() != null ? c.getHouseholdMembers().stream()
                        .map(hm -> HouseholdMemberResponse.builder()
                                .id(hm.getId())
                                .fullName(hm.getFullName())
                                .relation(hm.getRelation())
                                .phone(hm.getPhone())
                                .dateOfBirth(hm.getDateOfBirth())
                                .cccd(hm.getCccd())
                                .build())
                        .collect(Collectors.toList()) : null)
                .build();
    }

    private static String formatDate(LocalDate date) {
        return date != null ? date.format(DATE_FMT) : "";
    }

    private static String formatMoney(BigDecimal amount) {
        if (amount == null) {
            return "";
        }
        return VND.format(amount.longValue());
    }

    private static String formatDecimal(BigDecimal value) {
        return value != null ? value.toPlainString() : "";
    }

    private static String nullToEmpty(String value) {
        return value != null ? value : "";
    }

    private static String leaseMonths(LocalDate start, LocalDate end) {
        if (start == null || end == null) {
            return "";
        }
        return String.valueOf(ChronoUnit.MONTHS.between(start, end));
    }

    private static String formatRentalUnit(Property property, Room room) {
        StringBuilder sb = new StringBuilder(nullToEmpty(property.getPropertyName()));
        if (room != null && room.getRoomNumber() != null && !room.getRoomNumber().isBlank()) {
            sb.append(" - Phòng ").append(room.getRoomNumber());
        }
        if (property.getAddress() != null && !property.getAddress().isBlank()) {
            sb.append(" (").append(property.getAddress()).append(")");
        }
        return sb.toString();
    }
}
