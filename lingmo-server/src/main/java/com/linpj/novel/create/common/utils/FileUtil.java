package com.linpj.novel.create.common.utils;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;


/**
 * @author HL
 */
@Component
public class FileUtil {

    /** 端点 */
    @Value("${minio.endpoint}")
    private String endpoint;
    /** Minio客户端 */
    private final MinioClient minioClient;

    /** bucket文件名称 */
    @Value("${minio.bucketFileName}")
    private String bucketFileName;

    public FileUtil(MinioClient minioClient) {
        this.minioClient = minioClient;
    }


    /**
     * 进行MultipartFile类型文件的桶上传
     *
     * @param file
     * @return
     */
    public String upload(MultipartFile file) {
        //判断文件格式
        String filename = file.getOriginalFilename();
        String objectName = generateObjectName(filename);

        String bucketName = determineSuffix(filename);
        if (bucketName == null || bucketName.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "存储桶名称不能为空");
        }

        try {
            ensureBucket(bucketName);
            minioClient.putObject(
                    PutObjectArgs.builder()
                            .bucket(bucketName)
                            .object(objectName)
                            .stream(file.getInputStream(), file.getSize(), -1)
                            .contentType(file.getContentType())
                            .build()
            );

            return generatePreviewUrl(bucketName, objectName);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "文件上传失败");
        }
    }

    /**
     * 字节数组上传（DEF-09 配套）：上传经过 ImageGuard 净化的字节（jpg/png 重编码产物等）。
     * filename 只用于生成对象名与分桶后缀，内容已由调用方校验。
     */
    public String upload(byte[] bytes, String filename, String contentType) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件内容为空");
        }
        String objectName = generateObjectName(filename);
        String bucketName = determineSuffix(filename);
        if (bucketName == null || bucketName.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "存储桶名称不能为空");
        }
        try {
            ensureBucket(bucketName);
            minioClient.putObject(
                    PutObjectArgs.builder()
                            .bucket(bucketName)
                            .object(objectName)
                            .stream(new java.io.ByteArrayInputStream(bytes), bytes.length, -1)
                            .contentType(contentType)
                            .build()
            );
            return generatePreviewUrl(bucketName, objectName);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "文件上传失败");
        }
    }

    /**
     * 桶懒创建（B0-2 配套：换部署环境后桶不必预建——首个上传自动建桶）。
     * 失败不做独立包装：探测/建桶异常与上传异常同走 catch 的"文件上传失败"语义。
     */
    private void ensureBucket(String bucketName) throws Exception {
        boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucketName).build());
        if (!exists) {
            minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucketName).build());
        }
    }


    /**
     * 下载
     *
     * @param objectName
     * @param fileName
     * @return
     */
    public String download(String objectName, String fileName) {
        String bucketName = determineSuffix(fileName);
        return generatePreviewUrl(bucketName, objectName);
    }



    /**
     * 根据url进行删除文件
     * @param fileUrl
     */
    public void deleteByUrl(String fileUrl){
        if (fileUrl == null || fileUrl.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件URL不能为空");
        }

        try {
            Map<String, String> map = generateParams(fileUrl);
            String bucketName = map.get("bucketName");
            String objectName = map.get("objectName");

            minioClient.removeObject(
                    RemoveObjectArgs.builder()
                            .bucket(bucketName)
                            .object(objectName)
                            .build()
            );
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "文件删除失败");
        }
    }

    /**
     * 下载文件并返回字节数组
     *
     * @param objectName 对象名称
     * @param fileName   文件名
     * @return 文件字节数组
     */
    public byte[] downloadAsBytes(String objectName, String fileName) {
        String bucketName = determineSuffix(fileName);
        try {
            InputStream inputStream = minioClient.getObject(
                    GetObjectArgs.builder()
                            .bucket(bucketName)
                            .object(objectName)
                            .build()
            );
            return inputStream.readAllBytes();
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "文件下载失败");
        }
    }

    /**
     * 下载文件并返回输入流
     *
     * @param objectName 对象名称
     * @param fileName   文件名
     * @return 文件输入流
     */
    public InputStream downloadAsStream(String objectName, String fileName) {
        String bucketName = determineSuffix(fileName);
        try {
            return minioClient.getObject(
                    GetObjectArgs.builder()
                            .bucket(bucketName)
                            .object(objectName)
                            .build()
            );
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "获取文件流失败");
        }
    }

    /**
     * 通过文件链接下载文件并返回字节数组
     *
     * @param fileUrl 文件链接
     * @return 文件字节数组
     */
    public byte[] downloadByUrlAsBytes(String fileUrl) {
        if (fileUrl == null || fileUrl.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件URL不能为空");
        }

        try {
            Map<String, String> map = generateParams(fileUrl);

            String bucketName = map.get("bucketName");
            String objectName = map.get("objectName");

            InputStream inputStream = minioClient.getObject(
                    GetObjectArgs.builder()
                            .bucket(bucketName)
                            .object(objectName)
                            .build()
            );
            return inputStream.readAllBytes();
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "文件下载失败");
        }
    }

/**
 * 通过文件链接下载文件并返回输入流
 *
 * @param fileUrl 文件链接
 * @return 文件输入流
 */
    public InputStream downloadByUrlAsStream(String fileUrl) {
        if (fileUrl == null || fileUrl.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件URL不能为空");
        }

        try {
            Map<String, String> map = generateParams(fileUrl);

            String bucketName = map.get("bucketName");
            String objectName = map.get("objectName");

            return minioClient.getObject(
                    GetObjectArgs.builder()
                            .bucket(bucketName)
                            .object(objectName)
                            .build()
            );
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "获取文件流失败");
        }
    }

    /** 生成参数 */
    public Map<String, String> generateParams(String fileUrl) {
        String bucketName = null;
        String objectName = null;
        try {
            URI uri = new URI(fileUrl);
            String path = uri.getPath();

            if (path == null || path.length() <= 1) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "URL 路径无效");
            }

            String pathWithoutSlash = path.substring(1);

            int firstSlash = pathWithoutSlash.indexOf('/');
            if (firstSlash == -1) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "URL 中未包含文件路径");
            }

            bucketName = pathWithoutSlash.substring(0, firstSlash);
            objectName = pathWithoutSlash.substring(firstSlash + 1);
        } catch (URISyntaxException e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件URL格式错误");
        }

        if (bucketName.isEmpty() || objectName.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "解析出的桶名或对象名为空");
        }
        Map<String, String> map = new HashMap<>();
        map.put("bucketName", bucketName);
        map.put("objectName", objectName);
        return map;
    }

    //生成永久访问链接
    private String generatePreviewUrl(String bucketName, String objectName) {
        // 格式: http://endpoint/bucket/object
        return String.format("%s/%s/%s", endpoint, bucketName, objectName);
    }

    //生成唯一文件名
    private String generateObjectName(String originalFileName) {
        // 获取文件扩展名
        String fileExtension = "";
        if (originalFileName != null && originalFileName.contains(".")) {
            fileExtension = originalFileName.substring(originalFileName.lastIndexOf("."));
        }

        // 生成唯一文件名：日期 + UUID + 扩展名
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String uuid = UUID.randomUUID().toString().replace("-", "").substring(0, 8);

        return String.format("uploads/%s/%s_%s%s",
                LocalDate.now().toString().replace("-", ""),
                timestamp, uuid, fileExtension);
    }

    //对文件名进行切割并判断其后缀
    private String determineSuffix(String filename) {

        String substring = filename.substring(filename.lastIndexOf("."));
        List<String> allowedSuffix = Arrays.asList(".jpg", ".jpeg", ".png", ".gif", ".webp");
        if (allowedSuffix.contains(substring.toLowerCase())) {
            return bucketFileName;
        } else {
            return bucketFileName;
        }
    }
}
