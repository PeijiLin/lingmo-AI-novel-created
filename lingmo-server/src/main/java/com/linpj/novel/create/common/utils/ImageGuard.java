package com.linpj.novel.create.common.utils;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

/**
 * 图片内容守卫（DEF-09，2026-12-15 测试修复）。
 *
 * <p>头像/封面上传此前仅校验扩展名 + 大小 + 声明 MIME：纯文本改名为 .jpg 即可入库。
 * 本守卫按扩展名做魔数校验 + 真实可解码校验；jpg/png 解码后重编码落库（剥离 EXIF 等附加数据，
 * 消除 polyglot 隐患）；webp 仅做 RIFF/WEBP 容器校验（JDK 无 webp 编码器，无法重编码，
 * 明示取舍）。校验失败一律 PARAMS_ERROR「文件内容与扩展名不符或图片已损坏」。
 */
public final class ImageGuard {

    private ImageGuard() {
    }

    /**
     * 校验并净化图片字节；合法时返回可落库的字节（jpg/png 为重编码产物，webp 为原字节）。
     *
     * @param content   原始文件字节
     * @param extension 小写扩展名（不含点）：jpg/jpeg/png/webp
     * @return 净化后的字节
     * @throws BusinessException 内容不符/损坏/扩展名不支持
     */
    public static byte[] sanitize(byte[] content, String extension) {
        if (content == null || content.length == 0 || extension == null || extension.isBlank()) {
            throw mismatch();
        }
        return switch (extension) {
            case "jpg", "jpeg" -> reencode(content, true);
            case "png" -> reencode(content, false);
            case "webp" -> checkWebp(content);
            default -> throw mismatch();
        };
    }

    /** jpg/png：魔数校验 + ImageIO 解码 + 同格式重编码（剥离元数据） */
    private static byte[] reencode(byte[] content, boolean jpeg) {
        if (jpeg && !startsWith(content, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})) {
            throw mismatch();
        }
        if (!jpeg && !startsWith(content, new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A})) {
            throw mismatch();
        }
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(content));
        } catch (Exception e) {
            throw mismatch();
        }
        if (image == null) {
            throw mismatch();
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            // jpg 没有透明通道：TYPE_INT_RGB 重画一次，避免 PNG 带 alpha 转 jpg 变红底
            BufferedImage flattened = new BufferedImage(image.getWidth(), image.getHeight(),
                    BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D graphics = flattened.createGraphics();
            try {
                graphics.drawImage(image, 0, 0, null);
            } finally {
                graphics.dispose();
            }
            if (!ImageIO.write(flattened, jpeg ? "jpg" : "png", out)) {
                throw mismatch();
            }
            return out.toByteArray();
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw mismatch();
        }
    }

    /** webp：RIFF 容器 + WEBP 声明 + VP8/VP8L/VP8X 分块魔数（无重编码，原字节返回） */
    private static byte[] checkWebp(byte[] content) {
        if (content.length < 16
                || content[0] != 'R' || content[1] != 'I' || content[2] != 'F' || content[3] != 'F'
                || content[8] != 'W' || content[9] != 'E' || content[10] != 'B' || content[11] != 'P') {
            throw mismatch();
        }
        String chunk = new String(content, 12, 4, java.nio.charset.StandardCharsets.US_ASCII);
        if (!chunk.equals("VP8 ") && !chunk.equals("VP8L") && !chunk.equals("VP8X")) {
            throw mismatch();
        }
        return content;
    }

    /** 开始 */
    private static boolean startsWith(byte[] content, byte[] magic) {
        if (content.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (content[i] != magic[i]) {
                return false;
            }
        }
        return true;
    }

    /** 不一致 */
    private static BusinessException mismatch() {
        return new BusinessException(ErrorCode.PARAMS_ERROR, "文件内容与扩展名不符或图片已损坏");
    }
}
