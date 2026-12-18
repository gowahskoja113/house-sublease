package com.sep490.slms2026.util;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm tra template hợp đồng căn hộ render được, không còn placeholder.
 *
 * <p>Test chỉ đọc file, không ghi đè file trong repo. Muốn sinh lại template classpath
 * từ {@code docs/Template_contract_source.docx} thì chạy:</p>
 * <pre>
 * ./mvnw test -Dtest=ContractDraftTemplateBuilderTest -Dslms.regenerateContractTemplate=true
 * </pre>
 */
class ContractDraftTemplateBuilderTest {

    private static final Path SOURCE = Path.of("docs/Template_contract_source.docx");
    private static final Path CLASSPATH_TEMPLATE =
            Path.of("src/main/resources/templates/contract/tenant-apartment-draft-template.docx");
    private static final boolean REGENERATE = Boolean.getBoolean("slms.regenerateContractTemplate");

    @Test
    void committedClasspathTemplate_rendersWithoutPlaceholders() throws Exception {
        assertTrue(Files.exists(CLASSPATH_TEMPLATE), "Thiếu template classpath: " + CLASSPATH_TEMPLATE);
        byte[] template = Files.readAllBytes(CLASSPATH_TEMPLATE);

        assertRendersCompletely(template);
        assertRendersCompletely(normalize(template));
    }

    @Test
    void buildApartmentDraftTemplate_fromSourceDocx() throws Exception {
        assertTrue(Files.exists(SOURCE), "Thiếu file nguồn: " + SOURCE);

        byte[] template;
        try (InputStream in = Files.newInputStream(SOURCE)) {
            template = ApartmentDraftTemplateBuilder.buildFromSource(in);
        }
        assertRendersCompletely(template);

        if (REGENERATE) {
            Files.write(CLASSPATH_TEMPLATE, template);
        }
    }

    private static void assertRendersCompletely(byte[] template) throws Exception {
        byte[] rendered = DocxTemplateRenderer.render(new ByteArrayInputStream(template), sampleValues());
        assertFalse(ApartmentDraftTemplateBuilder.containsUnresolvedPlaceholders(rendered),
                "DOCX render vẫn còn placeholder chưa thay");
    }

    /** Chạy {@link ApartmentDraftTemplateBuilder#normalizePreparedTemplate} trên word/document.xml. */
    private static byte[] normalize(byte[] docx) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(docx))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entries.put(entry.getName(), zis.readAllBytes());
                zis.closeEntry();
            }
        }
        byte[] documentXml = entries.get("word/document.xml");
        assertNotNull(documentXml, "Thiếu word/document.xml");
        String xml = ApartmentDraftTemplateBuilder.normalizePreparedTemplate(
                new String(documentXml, StandardCharsets.UTF_8));
        entries.put("word/document.xml", xml.getBytes(StandardCharsets.UTF_8));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static Map<String, String> sampleValues() {
        Map<String, String> sample = new HashMap<>();
        sample.put("contractCode", "TC-TEST-001");
        sample.put("signPlace", "TP. HCM");
        sample.put("signDay", "9");
        sample.put("signMonth", "7");
        sample.put("signYear", "2026");
        sample.put("tenantFullName", "Nguyễn Văn A");
        sample.put("tenantCccd", "001234567890");
        sample.put("tenantDob", "01/01/1990");
        sample.put("tenantCccdIssueDate", "15/03/2021");
        sample.put("tenantCccdIssuePlace", "CA TP. Hồ Chí Minh");
        sample.put("tenantAddress", "123 Đường ABC, Q1");
        sample.put("tenantPhone", "0901234567");
        sample.put("householdMembers", "Không có thành viên ở cùng.\n\n");
        sample.put("rentalUnit", "Sunrise Tower - Phòng 101");
        sample.put("areaSize", "45");
        sample.put("leaseDurationMonths", "12");
        sample.put("startDate", "09/07/2026");
        sample.put("endDate", "09/07/2027");
        sample.put("rentAmount", "8.000.000");
        sample.put("rentAmountInWords", "tám triệu đồng");
        sample.put("deposit", "16.000.000");
        sample.put("depositInWords", "mười sáu triệu đồng");
        sample.put("equipmentSnapshot", "Giường, tủ, điều hòa");
        return sample;
    }
}
