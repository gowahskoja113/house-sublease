package com.sep490.slms2026.service;

/**
 * Kiểm tra quyền theo bản ghi: ADMIN được tất cả; MANAGER chỉ thao tác trên tòa nhà mình là
 * {@code operationManagerId}. Ném {@link org.springframework.security.access.AccessDeniedException} (403) nếu sai.
 */
public interface PropertyAccessService {

    void assertCanManageProperty(Long propertyId);

    /** Như {@link #assertCanManageProperty(Long)} nhưng theo hợp đồng thuê (tòa nhà của hợp đồng). */
    void assertCanManageContract(Long contractId);
}
