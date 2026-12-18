package com.sep490.slms2026.imports;

import com.sep490.slms2026.exception.BusinessException;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Component
public class PropertyImageZipParser {

    private static final Set<String> IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp");
    private static final Set<String> IGNORED_NAMES = Set.of(".ds_store", "thumbs.db", "desktop.ini");

    /*
     * Toàn bộ ảnh được giữ trong RAM trước khi lưu (heap production -Xmx1g). Giới hạn theo dung lượng
     * SAU giải nén để một file zip nhỏ nhưng nén cực mạnh (zip bomb) không làm sập server.
     */
    static final int MAX_IMAGE_BYTES = 20 * 1024 * 1024;
    static final long MAX_TOTAL_BYTES = 300L * 1024 * 1024;
    static final int MAX_IMAGES = 2000;

    public List<ParsedZipImage> parse(MultipartFile zipFile) {
        String originalName = zipFile.getOriginalFilename();
        if (originalName == null || !originalName.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new BusinessException("File phải là định dạng .zip");
        }

        List<ParsedZipImage> images = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        long totalBytes = 0;

        try (InputStream input = zipFile.getInputStream();
             ZipInputStream zis = new ZipInputStream(input)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String entryPath = normalizePath(entry.getName());
                if (entryPath.contains("..")) {
                    skipped.add(entryPath + " (path không hợp lệ)");
                    continue;
                }
                if (shouldIgnoreEntry(entryPath)) {
                    continue;
                }
                if (!isImageFile(entryPath)) {
                    skipped.add(entryPath + " (không phải ảnh)");
                    continue;
                }

                String contractCode = extractContractCode(entryPath);
                if (contractCode == null) {
                    skipped.add(entryPath + " (cấu trúc folder không hợp lệ — cần {contractCode}/ảnh hoặc {folder}/{contractCode}/ảnh)");
                    continue;
                }

                if (images.size() >= MAX_IMAGES) {
                    throw new BusinessException("File zip có quá " + MAX_IMAGES + " ảnh, hãy chia nhỏ để import");
                }
                byte[] content = zis.readNBytes(MAX_IMAGE_BYTES + 1);
                if (content.length > MAX_IMAGE_BYTES) {
                    throw new BusinessException("Ảnh " + entryPath + " vượt quá "
                            + (MAX_IMAGE_BYTES / 1024 / 1024) + " MB");
                }
                if (content.length == 0) {
                    skipped.add(entryPath + " (file rỗng)");
                    continue;
                }
                totalBytes += content.length;
                if (totalBytes > MAX_TOTAL_BYTES) {
                    throw new BusinessException("Tổng dung lượng ảnh sau giải nén vượt quá "
                            + (MAX_TOTAL_BYTES / 1024 / 1024) + " MB, hãy chia nhỏ file zip");
                }

                String fileName = entryPath.substring(entryPath.lastIndexOf('/') + 1);
                images.add(new ParsedZipImage(contractCode.trim(), fileName, content));
            }
        } catch (IOException ex) {
            throw new BusinessException("Không đọc được file zip: " + ex.getMessage());
        }

        return images;
    }

    private String normalizePath(String path) {
        return path.replace('\\', '/').replaceAll("^/+", "");
    }

    private boolean shouldIgnoreEntry(String entryPath) {
        String lower = entryPath.toLowerCase(Locale.ROOT);
        if (lower.startsWith("__macosx/") || lower.contains("/__macosx/")) {
            return true;
        }
        String fileName = lower.substring(lower.lastIndexOf('/') + 1);
        return IGNORED_NAMES.contains(fileName) || fileName.startsWith("._");
    }

    private boolean isImageFile(String entryPath) {
        int dot = entryPath.lastIndexOf('.');
        if (dot < 0) {
            return false;
        }
        String ext = entryPath.substring(dot + 1).toLowerCase(Locale.ROOT);
        return IMAGE_EXTENSIONS.contains(ext);
    }

    /**
     * Chấp nhận:
     * - HD001/mat-tien.jpg
     * - import-media/HD001/mat-tien.jpg
     * Bỏ qua lồng sâu hơn 1 cấp contractCode.
     */
    private String extractContractCode(String entryPath) {
        String[] parts = entryPath.split("/");
        if (parts.length == 2) {
            return parts[0];
        }
        if (parts.length == 3) {
            return parts[1];
        }
        return null;
    }
}
