
package com.example.filelab.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FileStorageConfigTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldRejectQuarantineDirectoryWhenItIsSymbolicLink() throws IOException {

        //测试验证：当隔离目录本身是符号链接时，配置初始化应该失败。

        // 1. 创建正常的上传目录
        Path uploadDir = Files.createDirectory(tempDir.resolve("uploads"));

        // 2. 创建隔离目录的真实目标
        Path realQuarantineDir =
                Files.createDirectory(tempDir.resolve("real-quarantine"));

        // 3. 创建指向真实隔离目录的符号链接
        Path quarantineLink = tempDir.resolve("quarantine-link");

        try {
            Files.createSymbolicLink(quarantineLink, realQuarantineDir);
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            org.junit.jupiter.api.Assumptions.abort(
                    "当前系统不支持创建符号链接，跳过该测试"
            );
        }

        // 4. 配置 FileStorageConfig
        FileStorageConfig config = new FileStorageConfig();
        config.setUploadDir(uploadDir.toString());
        config.setQuarantineDir(quarantineLink.toString());

        // 5. 预期初始化失败
        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                config::init
        );

        assertEquals(
                "文件隔离目录不能是符号链接",
                exception.getMessage()
        );
    }

    @Test
    void shouldRejectUploadDirectoryWhenItIsSymbolicLink() throws IOException {

        // 测试验证：当上传目录本身是符号链接时，配置初始化应该失败。

        Path realUploadDir =
                Files.createDirectory(tempDir.resolve("real-uploads"));

        Path uploadLink = tempDir.resolve("upload-link");

        Files.createSymbolicLink(uploadLink, realUploadDir);

        Path quarantineDir =
                Files.createDirectory(tempDir.resolve("quarantine"));

        FileStorageConfig config = new FileStorageConfig();
        config.setUploadDir(uploadLink.toString());
        config.setQuarantineDir(quarantineDir.toString());

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                config::init
        );

        assertEquals(
                "文件上传目录不能是符号链接",
                exception.getMessage()
        );
    }

    @Test
    void shouldInitializeWhenBothDirectoriesAreNormalDirectories() throws IOException {

        //测试正常目录

        Path uploadDir = tempDir.resolve("uploads");
        Path quarantineDir = tempDir.resolve("quarantine");

        FileStorageConfig config = new FileStorageConfig();
        config.setUploadDir(uploadDir.toString());
        config.setQuarantineDir(quarantineDir.toString());

        config.init();

        assertEquals(uploadDir.toRealPath(), config.getUploadRoot());
        assertEquals(quarantineDir.toRealPath(), config.getQuarantineRoot());
    }

    @Test
    void shouldRejectWhenUploadAndQuarantineDirectoriesAreSame() {

        //测试上传目录和隔离目录不能相同

        Path sameDir = tempDir.resolve("file-storage");

        FileStorageConfig config = new FileStorageConfig();
        config.setUploadDir(sameDir.toString());
        config.setQuarantineDir(sameDir.toString());

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                config::init
        );

        assertEquals(
                "上传目录和隔离目录不能相同",
                exception.getMessage()
        );
    }

    @Test
    void shouldRejectWhenQuarantineDirectoryIsInsideUploadDirectory() {

        //测试隔离目录不能放在上传目录内部。

        Path uploadDir = tempDir.resolve("uploads");
        Path quarantineDir = uploadDir.resolve("quarantine");

        FileStorageConfig config = new FileStorageConfig();
        config.setUploadDir(uploadDir.toString());
        config.setQuarantineDir(quarantineDir.toString());

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                config::init
        );

        assertEquals(
                "隔离目录不能位于上传目录内部",
                exception.getMessage()
        );
    }
}
