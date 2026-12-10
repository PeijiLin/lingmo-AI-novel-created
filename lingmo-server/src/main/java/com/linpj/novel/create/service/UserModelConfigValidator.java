package com.linpj.novel.create.service;

import com.linpj.novel.create.config.UserModelProperties;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * 用户自填模型配置的入参校验与 SSRF 防线。
 *
 * <p>服务端会主动请求用户填写的 baseUrl，因此校验必须在保存与测试连接两处一致执行：
 * 主机名解析出的全部 IP 都要过策略——公网仅 https；回环（localhost/127.0.0.1）允许 http
 * （本地 Ollama 等场景）；RFC1918 私有地址默认拒绝，管理员显式开启才放行；链路本地/
 * 云元数据/组播/保留段一律拒绝。DNS 校验后到实际请求之间仍有重绑定窗口，这里只做
 * 入参侧防线，不冒充完整的出口隔离。
 */
@Component
public class UserModelConfigValidator {

    private final boolean allowPrivateBaseUrl;

    @Autowired
    public UserModelConfigValidator(UserModelProperties properties) {
        this(properties != null && properties.isAllowPrivateBaseUrl());
    }

    public UserModelConfigValidator(boolean allowPrivateBaseUrl) {
        this.allowPrivateBaseUrl = allowPrivateBaseUrl;
    }

    /** 校验并规范化 baseUrl（去末尾斜杠）；不合法抛 PARAMS_ERROR。 */
    public String normalizeBaseUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "接口地址不能为空");
        }
        String value = raw.trim();
        if (containsWhitespaceOrControl(value) || value.length() > 512) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "接口地址不合法");
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "接口地址不合法");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "接口地址仅支持 http/https");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "接口地址不合法");
        }
        checkAddressPolicy(scheme, uri.getHost());
        String path = uri.getPath() == null ? "" : uri.getPath();
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        StringBuilder normalized = new StringBuilder();
        normalized.append(scheme).append("://").append(uri.getHost());
        if (uri.getPort() >= 0) {
            normalized.append(':').append(uri.getPort());
        }
        normalized.append(path);
        return normalized.toString();
    }

    /** 模型名校验：1..128 字符，无空白与控制字符。 */
    public void validateModel(String model) {
        if (model == null || model.isBlank() || model.length() > 128 || containsWhitespaceOrControl(model)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "模型名不合法（1..128 字符，不能含空白）");
        }
    }

    public void validateApiKey(String apiKey) {
        if (apiKey == null || apiKey.isBlank() || apiKey.length() > 512 || containsWhitespaceOrControl(apiKey)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "API Key 不合法");
        }
    }

    private void checkAddressPolicy(String scheme, String host) {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "接口地址域名无法解析");
        }
        if (addresses.length == 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "接口地址域名无法解析");
        }
        boolean allLoopback = true;
        boolean anyPrivate = false;
        for (InetAddress address : addresses) {
            if (isAlwaysRejected(address)) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "接口地址指向不被允许的网络地址");
            }
            if (!address.isLoopbackAddress()) {
                allLoopback = false;
            }
            if (isPrivate(address)) {
                anyPrivate = true;
            }
        }
        if (allLoopback) {
            return; // http/https 均可（本地模型服务）
        }
        if (anyPrivate) {
            if (!allowPrivateBaseUrl) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "接口地址指向私有网络地址，如需使用请联系管理员开启");
            }
            return;
        }
        if (!"https".equals(scheme)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "公网接口地址必须使用 https");
        }
    }

    /** 链路本地（含云元数据 169.254.169.254）、组播、未指定与保留段一律拒绝。 */
    private boolean isAlwaysRejected(InetAddress address) {
        if (address.isLinkLocalAddress() || address.isMulticastAddress() || address.isAnyLocalAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet6Address) {
            // 2001:db8::/32 文档段；ULA(fc00::/7) 走私有分类不在此拒绝
            return (bytes[0] & 0xFF) == 0x20 && (bytes[1] & 0xFF) == 0x01
                    && (bytes[2] & 0xFF) == 0x0D && (bytes[3] & 0xFF) == 0xB8;
        }
        int a = bytes[0] & 0xFF;
        int b = bytes[1] & 0xFF;
        int c = bytes[2] & 0xFF;
        if (a == 0 || a >= 240) {
            return true; // 软件保留 / 240.0.0.0/4
        }
        if (a == 192 && b == 0 && c == 2) return true;          // 192.0.2.0/24 TEST-NET-1
        if (a == 198 && b == 51 && c == 100) return true;       // 198.51.100.0/24 TEST-NET-2
        if (a == 203 && b == 0 && c == 113) return true;        // 203.0.113.0/24 TEST-NET-3
        if (a == 198 && (b == 18 || b == 19)) return true;      // 198.18.0.0/15 基准测试段
        return false;
    }

    /** RFC1918、CGNAT 100.64.0.0/10、IPv6 ULA fc00::/7。 */
    private boolean isPrivate(InetAddress address) {
        if (address.isSiteLocalAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet6Address) {
            return (bytes[0] & 0xFE) == 0xFC;
        }
        int a = bytes[0] & 0xFF;
        int b = bytes[1] & 0xFF;
        return a == 100 && (b & 0xC0) == 0x40;
    }

    private boolean containsWhitespaceOrControl(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (Character.isWhitespace(ch) || Character.isISOControl(ch)) {
                return true;
            }
        }
        return false;
    }
}
