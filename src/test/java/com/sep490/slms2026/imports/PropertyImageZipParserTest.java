package com.sep490.slms2026.imports;

import com.sep490.slms2026.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PropertyImageZipParserTest {

    private final PropertyImageZipParser parser = new PropertyImageZipParser();

    @Test
    void parsesImagesGroupedByContractCode() throws IOException {
        byte[] zip = zip(
                new Entry("HD001/mat-tien.jpg", new byte[]{1, 2, 3}),
                new Entry("import-media/HD002/phong-khach.png", new byte[]{4}),
                new Entry("HD001/ghi-chu.txt", new byte[]{5}),
                new Entry("__MACOSX/HD001/._mat-tien.jpg", new byte[]{6}));

        List<ParsedZipImage> images = parser.parse(file(zip));

        assertThat(images).extracting(ParsedZipImage::contractCode, ParsedZipImage::fileName)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("HD001", "mat-tien.jpg"),
                        org.assertj.core.groups.Tuple.tuple("HD002", "phong-khach.png"));
    }

    @Test
    void rejectsZipBombEntry() throws IOException {
        // 21 MB số 0 nén lại chỉ còn ~20 KB: kích thước file upload nhỏ, nhưng giải nén thì vượt giới hạn
        byte[] zip = zip(new Entry("HD001/bomb.jpg", new byte[PropertyImageZipParser.MAX_IMAGE_BYTES + 1024 * 1024]));
        assertThat(zip.length).isLessThan(1024 * 1024);

        assertThatThrownBy(() -> parser.parse(file(zip)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("vượt quá");
    }

    @Test
    void rejectsNonZipFile() {
        MockMultipartFile notZip = new MockMultipartFile("file", "anh.rar", "application/octet-stream", new byte[]{1});

        assertThatThrownBy(() -> parser.parse(notZip)).isInstanceOf(BusinessException.class);
    }

    private static MockMultipartFile file(byte[] content) {
        return new MockMultipartFile("file", "images.zip", "application/zip", content);
    }

    private record Entry(String name, byte[] content) { }

    private static byte[] zip(Entry... entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            for (Entry entry : entries) {
                zos.putNextEntry(new ZipEntry(entry.name()));
                zos.write(entry.content());
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
