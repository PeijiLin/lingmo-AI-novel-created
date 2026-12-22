package com.linpj.novel.create.common.utils;

import com.linpj.novel.create.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 图片守卫（DEF-09）：头像/封面必须校验真实图片内容（魔数 + 可解码），
 * jpg/png 解码重编码剥离元数据；webp 做 RIFF 容器校验（JDK 无 webp 编码器，不重编码）。
 */
class ImageGuardTest {

    private static byte[] pngBytes() throws Exception {
        return encode("png");
    }

    private static byte[] jpgBytes() throws Exception {
        return encode("jpg");
    }

    private static byte[] encode(String format) throws Exception {
        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    @Test
    void acceptsAndReencodesRealJpgAndPng() throws Exception {
        byte[] sanitized = ImageGuard.sanitize(jpgBytes(), "jpg");
        assertDoesNotThrow(() -> ImageIO.read(new ByteArrayInputStream(sanitized)));
        // 重编码后魔数仍正确
        assertThrows(BusinessException.class, () -> ImageGuard.sanitize(pngBytes(), "jpg"));
        assertDoesNotThrow(() -> ImageGuard.sanitize(pngBytes(), "png"));
    }

    @Test
    void rejectsTextDisguisedAsImage() {
        byte[] text = "这是纯文本内容".getBytes();
        assertThrows(BusinessException.class, () -> ImageGuard.sanitize(text, "jpg"));
        assertThrows(BusinessException.class, () -> ImageGuard.sanitize(text, "png"));
        assertThrows(BusinessException.class, () -> ImageGuard.sanitize(text, "webp"));
        assertThrows(BusinessException.class, () -> ImageGuard.sanitize(text, "gif"));
    }

    @Test
    void webpPassesContainerCheckUnchanged() {
        // 最小 RIFF/WEBP 容器头（RIFF <size> WEBP VP8L）：无法真解码，仅容器校验
        byte[] webp = new byte[] {
                'R', 'I', 'F', 'F', 0x10, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', 'L'
        };
        byte[] sanitized = ImageGuard.sanitize(webp, "webp");
        assertArrayEquals(webp, sanitized);
        // 缺 WEBP 声明 → 拒
        byte[] notWebp = new byte[] {'R', 'I', 'F', 'F', 0x10, 0, 0, 0, 'X', 'X', 'X', 'X'};
        assertThrows(BusinessException.class, () -> ImageGuard.sanitize(notWebp, "webp"));
    }

    @Test
    void rejectsUnknownExtension() {
        assertThrows(BusinessException.class, () -> ImageGuard.sanitize(pngBytes(), "bmp"));
    }
}
