package com.sep490.slms2026.migration;

import jakarta.persistence.EntityManagerFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.ManagedMappingType;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.converter.spi.JpaAttributeConverter;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Giữ CHECK constraint của các cột enum (lưu dạng chuỗi) khớp với giá trị enum trong code.
 *
 * <p>Hibernate chỉ sinh {@code CHECK (col IN (...))} lúc tạo bảng và không bao giờ cập nhật lại.
 * Thêm một giá trị enum mới thì insert sẽ lỗi vi phạm constraint trên DB cũ. Trước đây mỗi lần
 * như vậy phải viết tay một hàm {@code ensure...Constraint}. Lớp này làm việc đó tự động cho mọi
 * cột enum, dựa trên mapping thật của Hibernate.</p>
 *
 * <p>Quy tắc cho từng cột:</p>
 * <ul>
 *   <li>Constraint đã khớp enum → bỏ qua (trường hợp thường gặp, không ghi gì vào DB).</li>
 *   <li>Constraint dạng {@code col IN (...)} lệch với enum → thay bằng constraint mới
 *       {@code <table>_<column>_check}, trong một transaction. Nếu DB còn dòng mang giá trị
 *       cũ không có trong enum thì transaction rollback, constraint cũ được giữ nguyên.</li>
 *   <li>Cột có constraint viết tay dạng khác (ví dụ cho phép NULL tường minh) → không đụng tới.</li>
 *   <li>Cột chưa có constraint → thêm mới.</li>
 * </ul>
 *
 * <p>Tắt bằng {@code app.schema.enum-check-sync.enabled=false}.</p>
 */
@Slf4j
@Component
@Order(0)
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.schema.enum-check-sync.enabled", havingValue = "true", matchIfMissing = true)
public class EnumCheckConstraintSynchronizer implements ApplicationRunner {

    /**
     * Dạng PostgreSQL chuẩn hoá của {@code CHECK (col IN ('A','B'))}. Có hai cách viết tuỳ nguồn tạo:
     * <ul>
     *   <li>{@code ((col)::text = ANY ((ARRAY['A'::character varying, ...])::text[]))} — Hibernate / ALTER TABLE</li>
     *   <li>{@code ((col)::text = ANY (ARRAY[('A'::character varying)::text, ...]))} — nạp lại từ pg_dump</li>
     * </ul>
     */
    private static final Pattern SIMPLE_ENUM_CHECK = Pattern.compile(
            "^CHECK \\(\\(\\(\"?[^\"()]+\"?\\)::text = ANY \\((.*)\\)\\)\\)$");
    private static final Pattern QUOTED_VALUE = Pattern.compile("'((?:[^']|'')*)'::(?:character varying|text)");
    /** Phần còn lại sau khi bỏ các giá trị phải chỉ gồm vỏ ARRAY[...] và ép kiểu, không có OR/AND/IS NULL. */
    private static final Pattern ARRAY_SHELL = Pattern.compile("^[\\s(\\[\\]),:a-zA-Z]*$");
    private static final Pattern LOGICAL_KEYWORD = Pattern.compile("\\b(OR|AND|IS|NOT|NULL)\\b");

    private final EntityManagerFactory entityManagerFactory;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    /** Một cột enum lấy từ mapping Hibernate. */
    record EnumColumn(String table, String column, Class<? extends Enum<?>> enumType) {
        Set<String> allowedValues() {
            return Arrays.stream(enumType.getEnumConstants())
                    .map(Enum::name)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
        }
    }

    @Override
    public void run(ApplicationArguments args) {
        List<EnumColumn> columns = discoverEnumColumns();
        int changed = 0;
        for (EnumColumn column : columns) {
            try {
                if (sync(column)) {
                    changed++;
                }
            } catch (RuntimeException e) {
                log.warn("Không đồng bộ được CHECK constraint cho {}.{} ({}): {}",
                        column.table(), column.column(), column.enumType().getSimpleName(), e.getMessage());
            }
        }
        log.info("Enum CHECK constraint: đã kiểm tra {} cột, cập nhật {}", columns.size(), changed);
    }

    List<EnumColumn> discoverEnumColumns() {
        Map<String, EnumColumn> result = new LinkedHashMap<>();
        SessionFactoryImplementor sessionFactory = entityManagerFactory.unwrap(SessionFactoryImplementor.class);
        sessionFactory.getMappingMetamodel().forEachEntityDescriptor(
                persister -> collect(persister, result));
        return List.copyOf(result.values());
    }

    private void collect(ManagedMappingType type, Map<String, EnumColumn> result) {
        type.forEachAttributeMapping((AttributeMapping attribute) -> {
            if (attribute.isEmbeddedAttributeMapping()) {
                collect(attribute.asEmbeddedAttributeMapping().getEmbeddableTypeDescriptor(), result);
                return;
            }
            BasicValuedModelPart basic = attribute.asBasicValuedModelPart();
            if (basic == null || basic.isFormula()) {
                return;
            }
            EnumColumn column = toEnumColumn(basic);
            if (column != null) {
                // SINGLE_TABLE: lớp con lặp lại thuộc tính của lớp cha → khử trùng theo table.column
                result.putIfAbsent(column.table() + "." + column.column(), column);
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static EnumColumn toEnumColumn(BasicValuedModelPart basic) {
        JdbcMapping jdbcMapping = basic.getJdbcMapping();
        Class<?> javaType = jdbcMapping.getMappedJavaType().getJavaTypeClass();
        if (javaType == null || !javaType.isEnum()) {
            return null;
        }
        if (jdbcMapping.getValueConverter() instanceof JpaAttributeConverter<?, ?>) {
            return null; // @Convert tự viết: giá trị lưu không phải Enum.name()
        }
        if (!SqlTypes.isCharacterType(jdbcMapping.getJdbcType().getDdlTypeCode())) {
            return null; // EnumType.ORDINAL hoặc kiểu enum riêng của DB
        }
        return new EnumColumn(
                basic.getContainingTableExpression(),
                basic.getSelectionExpression(),
                (Class<? extends Enum<?>>) javaType);
    }

    /** @return true nếu đã thay đổi constraint trên DB */
    boolean sync(EnumColumn column) {
        Set<String> wanted = column.allowedValues();
        List<Map<String, Object>> existing = jdbcTemplate.queryForList("""
                SELECT c.conname AS name, pg_get_constraintdef(c.oid) AS definition
                FROM pg_constraint c
                JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
                WHERE c.contype = 'c'
                  AND c.conrelid = to_regclass(?)
                  AND array_length(c.conkey, 1) = 1
                  AND a.attname = ?
                """, column.table(), unquote(column.column()));

        for (Map<String, Object> row : existing) {
            Set<String> current = parseSimpleEnumCheck((String) row.get("definition"));
            if (current == null) {
                log.debug("Bỏ qua {}.{}: constraint {} viết tay", column.table(), column.column(), row.get("name"));
                return false;
            }
            if (current.equals(wanted)) {
                return false;
            }
        }

        String constraintName = unquote(column.table()) + "_" + unquote(column.column()) + "_check";
        String inList = wanted.stream()
                .map(v -> "'" + v.replace("'", "''") + "'")
                .collect(Collectors.joining(", "));
        transactionTemplate.executeWithoutResult(status -> {
            for (Map<String, Object> row : existing) {
                jdbcTemplate.execute("ALTER TABLE " + column.table()
                        + " DROP CONSTRAINT " + quote((String) row.get("name")));
            }
            jdbcTemplate.execute("ALTER TABLE " + column.table() + " ADD CONSTRAINT " + quote(constraintName)
                    + " CHECK (" + column.column() + " IN (" + inList + "))");
        });
        log.info("Đã cập nhật CHECK constraint {}.{} theo enum {}: {}",
                column.table(), column.column(), column.enumType().getSimpleName(), wanted);
        return true;
    }

    /** Trả về tập giá trị nếu là constraint dạng {@code col IN (...)}, ngược lại null. */
    static Set<String> parseSimpleEnumCheck(String definition) {
        if (definition == null) {
            return null;
        }
        Matcher matcher = SIMPLE_ENUM_CHECK.matcher(definition.trim());
        if (!matcher.matches()) {
            return null;
        }
        String arrayExpression = matcher.group(1);
        if (!arrayExpression.contains("ARRAY[")) {
            return null;
        }
        Set<String> values = new LinkedHashSet<>();
        Matcher value = QUOTED_VALUE.matcher(arrayExpression);
        while (value.find()) {
            values.add(value.group(1).replace("''", "'"));
        }
        String shell = QUOTED_VALUE.matcher(arrayExpression).replaceAll("").replace("ARRAY", "");
        if (values.isEmpty() || !ARRAY_SHELL.matcher(shell).matches()
                || LOGICAL_KEYWORD.matcher(shell).find()) {
            return null;
        }
        return values;
    }

    private static String unquote(String identifier) {
        return identifier.startsWith("\"") && identifier.endsWith("\"")
                ? identifier.substring(1, identifier.length() - 1)
                : identifier;
    }

    private static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
