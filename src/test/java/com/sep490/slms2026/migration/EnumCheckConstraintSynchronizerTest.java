package com.sep490.slms2026.migration;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static com.sep490.slms2026.migration.EnumCheckConstraintSynchronizer.parseSimpleEnumCheck;
import static org.assertj.core.api.Assertions.assertThat;

class EnumCheckConstraintSynchronizerTest {

    @Test
    void parsesHibernateGeneratedForm() {
        String def = "CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, "
                + "'PAID'::character varying, 'OVERDUE'::character varying])::text[])))";

        assertThat(parseSimpleEnumCheck(def)).containsExactly("PENDING", "PAID", "OVERDUE");
    }

    @Test
    void parsesFormReloadedFromPgDump() {
        String def = "CHECK (((role)::text = ANY (ARRAY[('ROLE_ADMIN'::character varying)::text, "
                + "('ROLE_USER'::character varying)::text])))";

        assertThat(parseSimpleEnumCheck(def)).containsExactly("ROLE_ADMIN", "ROLE_USER");
    }

    @Test
    void parsesQuotedColumnName() {
        String def = "CHECK (((\"type\")::text = ANY ((ARRAY['ELECTRIC'::character varying])::text[])))";

        assertThat(parseSimpleEnumCheck(def)).isEqualTo(Set.of("ELECTRIC"));
    }

    @Test
    void ignoresHandWrittenConstraints() {
        List<String> handWritten = List.of(
                // cho phép NULL tường minh
                "CHECK (((status IS NULL) OR ((status)::text = ANY ((ARRAY['A'::character varying])::text[]))))",
                "CHECK ((status IS NULL) OR ((status)::text = ANY ((ARRAY['A'::character varying])::text[])))",
                // điều kiện khác hẳn
                "CHECK ((amount >= (0)::numeric))",
                "CHECK (((status)::text <> 'X'::text))",
                "");

        for (String def : handWritten) {
            assertThat(parseSimpleEnumCheck(def)).as(def).isNull();
        }
        assertThat(parseSimpleEnumCheck(null)).isNull();
    }

    @Test
    void enumColumnListsConstantNamesInDeclarationOrder() {
        var column = new EnumCheckConstraintSynchronizer.EnumColumn("t", "c", Sample.class);

        assertThat(column.allowedValues()).containsExactly("FIRST", "SECOND");
    }

    private enum Sample { FIRST, SECOND }
}
