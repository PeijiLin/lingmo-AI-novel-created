package com.linpj.novel.create.mapper;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapperXmlBindingSmokeTest {

    @Test
    void everyCustomMapperMethodHasABoundStatement() throws Exception {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        GlobalConfig globalConfig = new GlobalConfig();
        globalConfig.setDbConfig(new GlobalConfig.DbConfig().setIdType(IdType.AUTO));
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);

        URL mapperDirUrl = getClass().getResource("/mapper");
        assertNotNull(mapperDirUrl);
        Path mapperDir = Paths.get(mapperDirUrl.toURI());
        try (Stream<Path> files = Files.list(mapperDir)) {
            files.filter(path -> path.toString().endsWith(".xml")).forEach(path -> {
                String resource = "mapper/" + path.getFileName();
                try (InputStream in = Files.newInputStream(path)) {
                    new XMLMapperBuilder(in, configuration, resource, configuration.getSqlFragments()).parse();
                } catch (Exception e) {
                    throw new IllegalStateException("Failed to parse " + resource, e);
                }
            });
        }

        URL moduleUrl = getClass().getResource("/com/linpj/novel/create/module");
        assertNotNull(moduleUrl);
        Path moduleDir = Paths.get(moduleUrl.toURI());
        try (Stream<Path> files = Files.walk(moduleDir)) {
            files.filter(path -> path.toString().endsWith(".class"))
                    .filter(path -> !path.getFileName().toString().contains("$"))
                    .filter(path -> {
                        String relative = moduleDir.relativize(path).toString().replace('\\', '/');
                        return relative.contains("/mapper/");
                    })
                    .forEach(path -> {
                        String relative = moduleDir.relativize(path).toString().replace('\\', '/');
                        String className = "com.linpj.novel.create.module."
                                + relative.substring(0, relative.length() - ".class".length()).replace('/', '.');
                        try {
                            Class<?> type = Class.forName(className);
                            if (!type.isInterface()) {
                                return;
                            }
                            for (Method method : type.getDeclaredMethods()) {
                                if (Modifier.isStatic(method.getModifiers())
                                        || method.isDefault()
                                        || method.isSynthetic()
                                        || method.isBridge()) {
                                    continue;
                                }
                                String statementId = type.getName() + "." + method.getName();
                                assertTrue(configuration.hasStatement(statementId),
                                        () -> "Missing MyBatis statement for " + statementId);
                            }
                        } catch (ClassNotFoundException e) {
                            throw new IllegalStateException(e);
                        }
                    });
        }

        assertFalse(configuration.getMappedStatementNames().isEmpty());
    }
}
