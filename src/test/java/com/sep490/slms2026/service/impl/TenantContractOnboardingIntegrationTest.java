package com.sep490.slms2026.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sep490.slms2026.entity.InboundContract;
import com.sep490.slms2026.entity.Property;
import com.sep490.slms2026.entity.TenantContract;
import com.sep490.slms2026.entity.TenantInvoice;
import com.sep490.slms2026.entity.User;
import com.sep490.slms2026.enums.ContractStatus;
import com.sep490.slms2026.enums.PaymentStatus;
import com.sep490.slms2026.enums.PropertyStatus;
import com.sep490.slms2026.repository.InboundContractRepository;
import com.sep490.slms2026.repository.PropertyRepository;
import com.sep490.slms2026.repository.TenantContractRepository;
import com.sep490.slms2026.repository.TenantInvoiceRepository;
import com.sep490.slms2026.repository.TenantPaymentRepository;
import com.sep490.slms2026.repository.UserRepository;
import com.sep490.slms2026.repository.ZoneRepository;
import com.sep490.slms2026.security.CustomUserDetails;
import com.sep490.slms2026.service.OtpService;
import com.sep490.slms2026.service.TenantOnboardingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Các luồng tiền / kích hoạt hợp đồng mà CV nhắc tới, chạy trên PostgreSQL thật (DB_URL):
 * <ul>
 *   <li>Webhook PayOS: sai chữ ký thì bỏ qua; gọi lại (kể cả song song) chỉ sinh 1 hoá đơn cọc + 1 giao dịch.</li>
 *   <li>Kích hoạt hợp đồng khi manager và tenant xác nhận OTP cùng lúc: khoá dòng nên không kẹt ở AWAITING_CONFIRM.</li>
 *   <li>Phân quyền theo bản ghi: manager khu khác không thao tác được hợp đồng (403).</li>
 * </ul>
 * OTP được mock (không gửi SMS thật); mọi thứ khác là bean thật.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "payos.checksum-key=" + TenantContractOnboardingIntegrationTest.CHECKSUM_KEY)
class TenantContractOnboardingIntegrationTest {

    static final String CHECKSUM_KEY = "test-payos-checksum-key";
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    private int port;

    @MockitoBean
    private OtpService otpService;

    @Autowired private TenantOnboardingService tenantOnboardingService;
    @Autowired private TenantContractRepository tenantContractRepository;
    @Autowired private TenantInvoiceRepository tenantInvoiceRepository;
    @Autowired private TenantPaymentRepository tenantPaymentRepository;
    @Autowired private PropertyRepository propertyRepository;
    @Autowired private InboundContractRepository inboundContractRepository;
    @Autowired private ZoneRepository zoneRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private TransactionTemplate tx;

    private final HttpClient http = HttpClient.newHttpClient();

    // ---------- PayOS webhook ----------

    @Test
    void webhookWithWrongSignatureChangesNothing() throws Exception {
        TenantContract contract = newContractAwaitingPayment();

        ObjectNode payload = webhookPayload(contract.getPayosOrderCode(), 10_000_000L);
        payload.put("signature", "0".repeat(64));
        JsonNode res = postJson("/api/v1/payos/webhook", payload.toString(), null, 200);

        assertThat(res.path("success").asBoolean()).isFalse();
        TenantContract after = tenantContractRepository.findById(contract.getId()).orElseThrow();
        assertThat(after.getPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(after.getStatus()).isEqualTo(ContractStatus.AWAITING_PAYMENT);
        assertThat(tenantInvoiceRepository.findByCode("HD-ONBOARD-" + contract.getId())).isEmpty();
    }

    @Test
    void webhookRetriedInParallelRecordsDepositExactlyOnce() throws Exception {
        TenantContract contract = newContractAwaitingPayment();
        String body = webhookPayload(contract.getPayosOrderCode(), 10_000_000L).toString();

        // 2 lần gọi cùng lúc (PayOS retry chồng nhau) + 1 lần gọi lại sau đó
        List<JsonNode> responses = runConcurrently(
                () -> postJson("/api/v1/payos/webhook", body, null, 200),
                () -> postJson("/api/v1/payos/webhook", body, null, 200));
        responses = new ArrayList<>(responses);
        responses.add(postJson("/api/v1/payos/webhook", body, null, 200));

        assertThat(responses).allSatisfy(r -> assertThat(r.path("success").asBoolean()).isTrue());

        TenantContract after = tenantContractRepository.findById(contract.getId()).orElseThrow();
        assertThat(after.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(after.getStatus()).isEqualTo(ContractStatus.AWAITING_CONFIRM);

        // Một QR cọc = hoá đơn onboard (cọc) + hoá đơn tiền thuê kỳ đầu; mỗi loại đúng 1 bản dù webhook đến 3 lần
        List<TenantInvoice> invoices = tenantInvoiceRepository.findByTenantContractId(contract.getId());
        assertThat(invoices).extracting(TenantInvoice::getCode)
                .containsExactlyInAnyOrder(
                        "HD-ONBOARD-" + contract.getId(),
                        "HD-RENT-" + contract.getId() + "-" + java.time.YearMonth.now());
        TenantInvoice onboard = tenantInvoiceRepository.findByCode("HD-ONBOARD-" + contract.getId()).orElseThrow();
        assertThat(tenantPaymentRepository.findByTenantInvoiceId(onboard.getId())).hasSize(1);
    }

    // ---------- Kích hoạt hợp đồng (dual OTP) ----------

    @Test
    void managerAndTenantConfirmingAtTheSameTimeActivatesTheContract() throws Exception {
        TenantContract contract = newContractAwaitingPayment();
        postJson("/api/v1/payos/webhook",
                webhookPayload(contract.getPayosOrderCode(), 10_000_000L).toString(), null, 200);

        Long contractId = contract.getId();
        User manager = userRepository.findByUsername("manager01").orElseThrow();
        User tenantUser = tx.execute(s -> {
            User u = tenantContractRepository.findById(contractId).orElseThrow().getTenant().getUser();
            u.getUsername(); // nạp trước khi rời transaction
            return u;
        });
        assertThat(tenantUser).as("webhook phải gắn tài khoản tenant từ SĐT nháp").isNotNull();

        runConcurrently(
                () -> asUser(manager, () -> tenantOnboardingService.confirmContract(contractId, "000000")),
                () -> asUser(tenantUser, () -> tenantOnboardingService.confirmContractByTenant(contractId, "000000")));

        TenantContract after = tenantContractRepository.findById(contractId).orElseThrow();
        assertThat(after.getManagerOtpVerifiedAt()).isNotNull();
        assertThat(after.getTenantOtpVerifiedAt()).isNotNull();
        assertThat(after.getStatus())
                .as("cả hai bên đã xác nhận thì hợp đồng phải ACTIVE, không được kẹt ở AWAITING_CONFIRM")
                .isEqualTo(ContractStatus.ACTIVE);
        assertThat(after.getActivatedAt()).isNotNull();
    }

    // ---------- Phân quyền theo bản ghi ----------

    @Test
    void managerOfAnotherBuildingGets403AndContractIsUntouched() throws Exception {
        TenantContract contract = newContractAwaitingPayment(); // toà nhà do manager01 phụ trách
        String path = "/api/v1/tenant-contracts/" + contract.getId();

        String otherManager = login("manager02");
        assertThat(send("POST", path + "/cancel", "", otherManager).statusCode()).isEqualTo(403);
        assertThat(send("POST", path + "/confirm", "{\"otp\":\"000000\"}", otherManager).statusCode()).isEqualTo(403);
        assertThat(send("GET", path + "/available-equipments", null, otherManager).statusCode()).isEqualTo(403);
        assertThat(tenantContractRepository.findById(contract.getId()).orElseThrow().getStatus())
                .isEqualTo(ContractStatus.AWAITING_PAYMENT);

        // manager phụ trách và admin vẫn dùng bình thường
        assertThat(send("GET", path + "/available-equipments", null, login("manager01")).statusCode()).isEqualTo(200);
        assertThat(send("GET", path + "/available-equipments", null, login("admin01")).statusCode()).isEqualTo(200);
    }

    // ---------- Fixture ----------

    /** Nhà nguyên căn do manager01 phụ trách, có HĐ chủ nhà hiệu lực, HĐ thuê chờ thanh toán cọc qua PayOS. */
    private TenantContract newContractAwaitingPayment() {
        User manager = userRepository.findByUsername("manager01").orElseThrow();
        String suffix = Long.toString(System.nanoTime(), 36).toUpperCase();
        LocalDate today = LocalDate.now();

        Property property = propertyRepository.save(Property.builder()
                .propertyName("IT house " + suffix)
                .propertyCode("IT" + suffix)
                .address("1 Test Street")
                .descriptions("integration test")
                .status(PropertyStatus.ACTIVE)
                .zone(zoneRepository.findAll().get(0))
                .operationManagerId(manager.getId())
                .renovationCompleted(true)
                .build());

        inboundContractRepository.save(InboundContract.builder()
                .property(property)
                .contractCode("IT-IN-" + suffix)
                .ownerName("Chủ nhà test")
                .totalRentAmount(new BigDecimal("100000000"))
                .startDate(today.minusMonths(1))
                .endDate(today.plusYears(1))
                .status(ContractStatus.ACTIVE)
                .build());

        return tenantContractRepository.save(TenantContract.builder()
                .property(property)
                .contractCode("IT-TC-" + suffix)
                .rentAmount(new BigDecimal("5000000"))
                .deposit(new BigDecimal("5000000"))
                .depositMonths(1)
                .moveInDate(today)
                .startDate(today)
                .endDate(today.plusMonths(6))
                .status(ContractStatus.AWAITING_PAYMENT)
                .paymentStatus(PaymentStatus.PENDING)
                .payosOrderCode(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_000_000_000L))
                .onboardQrAmount(new BigDecimal("10000000"))
                .onboardQrDepositAmount(new BigDecimal("5000000"))
                .onboardQrFirstRentAmount(new BigDecimal("5000000"))
                .draftTenantName("Khách Test")
                .draftTenantPhone("09" + String.format("%08d", ThreadLocalRandom.current().nextInt(100_000_000)))
                .build());
    }

    /** Payload giống PayOS gửi, ký HMAC-SHA256 trên các field của {@code data} sắp theo alphabet. */
    private static ObjectNode webhookPayload(long orderCode, long amount) throws Exception {
        ObjectNode data = JSON.createObjectNode();
        data.put("orderCode", orderCode);
        data.put("amount", amount);
        data.put("description", "COC " + orderCode);
        data.put("accountNumber", "0000000000");
        data.put("reference", "FT" + orderCode);
        data.put("transactionDateTime", "2026-12-20 10:00:00");
        data.put("currency", "VND");
        data.put("paymentLinkId", "pl-" + orderCode);
        data.put("code", "00");
        data.put("desc", "success");

        ObjectNode payload = JSON.createObjectNode();
        payload.put("code", "00");
        payload.put("desc", "success");
        payload.put("success", true);
        payload.set("data", data);
        payload.put("signature", sign(data));
        return payload;
    }

    private static String sign(JsonNode data) throws Exception {
        List<String> keys = new ArrayList<>();
        Iterator<String> it = data.fieldNames();
        it.forEachRemaining(keys::add);
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        for (String k : keys) {
            if (!sb.isEmpty()) sb.append('&');
            sb.append(k).append('=').append(data.get(k).asText());
        }
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(CHECKSUM_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(sb.toString().getBytes(StandardCharsets.UTF_8)));
    }

    // ---------- Helpers ----------

    @SafeVarargs
    private static <T> List<T> runConcurrently(Callable<T>... tasks) throws Exception {
        CyclicBarrier start = new CyclicBarrier(tasks.length);
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return task.call();
                }));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static <T> T asUser(User user, Callable<T> action) throws Exception {
        CustomUserDetails details = new CustomUserDetails(user);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        try {
            return action.call();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String login(String username) throws Exception {
        return postJson("/api/v1/auth/login",
                "{\"username\":\"" + username + "\",\"password\":\"123456\"}", null, 200)
                .get("token").asText();
    }

    private JsonNode postJson(String path, String body, String token, int expectedStatus) throws Exception {
        HttpResponse<String> res = send("POST", path, body, token);
        assertThat(res.statusCode()).as(res.body()).isEqualTo(expectedStatus);
        return JSON.readTree(res.body());
    }

    private HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }
}
