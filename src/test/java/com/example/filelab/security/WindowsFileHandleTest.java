
package com.example.filelab.security;

import com.sun.jna.Memory;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
class WindowsFileHandleTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldReadFileIdentityThroughWindowsHandle() throws Exception {
        // 创建一个真实测试文件
        Path testFile = tempDir.resolve("handle-test.txt");
        Files.writeString(testFile, "Windows handle security test");

        // 通过 Windows API 打开文件并取得句柄
        WinNT.HANDLE handle = Kernel32.INSTANCE.CreateFile(
                testFile.toString(),
                WinNT.GENERIC_READ,
                WinNT.FILE_SHARE_READ
                        | WinNT.FILE_SHARE_WRITE
                        | WinNT.FILE_SHARE_DELETE,
                null,
                WinNT.OPEN_EXISTING,
                WinNT.FILE_ATTRIBUTE_NORMAL,
                null
        );

        assertNotEquals(
                WinBase.INVALID_HANDLE_VALUE,
                handle,
                "Windows CreateFile 打开文件失败，错误码："
                        + Kernel32.INSTANCE.GetLastError()
        );

        try {
            // 为 FILE_ID_INFO 分配原生内存
            Memory memory = new Memory(WinBase.FILE_ID_INFO.sizeOf());

            // 从文件句柄读取文件身份信息
            boolean success =
                    Kernel32.INSTANCE.GetFileInformationByHandleEx(
                            handle,
                            WinBase.FileIdInfo,
                            memory,
                            new WinDef.DWORD(memory.size())
                    );

            assertTrue(
                    success,
                    "读取文件身份失败，Windows 错误码："
                            + Kernel32.INSTANCE.GetLastError()
            );

            WinBase.FILE_ID_INFO fileInfo =
                    new WinBase.FILE_ID_INFO(memory);

            fileInfo.read();

            // 文件卷序列号应当有效
            assertNotEquals(
                    0L,
                    fileInfo.VolumeSerialNumber,
                    "文件卷序列号不应为 0"
            );

            assertNotNull(fileInfo.FileId, "文件 ID 不应为空");

            System.out.println(
                    "Windows 文件句柄读取成功，卷序列号："
                            + Long.toUnsignedString(fileInfo.VolumeSerialNumber)
            );

            System.out.println("文件 ID：" + fileInfo.FileId);

        } finally {
            Kernel32.INSTANCE.CloseHandle(handle);
        }
    }


    @Test
    void shouldKeepOriginalFileIdentityAfterPathReplacement() throws Exception {

        //测试路径被替换后，原句柄是否仍然指向最初打开的文件

        Path originalPath = tempDir.resolve("original.txt");
        Path replacementPath = tempDir.resolve("replacement.txt");

        Files.writeString(originalPath, "original-content");
        Files.writeString(replacementPath, "replacement-content");

        WinNT.HANDLE handle = Kernel32.INSTANCE.CreateFile(
                originalPath.toString(),
                WinNT.GENERIC_READ,
                WinNT.FILE_SHARE_READ
                        | WinNT.FILE_SHARE_WRITE
                        | WinNT.FILE_SHARE_DELETE,
                null,
                WinNT.OPEN_EXISTING,
                WinNT.FILE_ATTRIBUTE_NORMAL,
                null
        );

        assertNotEquals(WinBase.INVALID_HANDLE_VALUE, handle);

        try {
            // 先读取原文件身份
            WinBase.FILE_ID_INFO before = readFileIdentity(handle);

            // 将原路径文件移走，再把另一个文件放到原路径
            Path movedOriginal = tempDir.resolve("moved-original.txt");
            Files.move(originalPath, movedOriginal);
            Files.move(replacementPath, originalPath);

            // 再次通过原句柄读取身份
            WinBase.FILE_ID_INFO after = readFileIdentity(handle);

            assertEquals(
                    before.VolumeSerialNumber,
                    after.VolumeSerialNumber,
                    "文件卷序列号发生变化"
            );

            assertArrayEquals(
                    toBytes(before.FileId),
                    toBytes(after.FileId),
                    "原句柄指向的文件身份发生变化"
            );

            assertEquals(
                    "replacement-content",
                    Files.readString(originalPath),
                    "原路径应当已经被替换"
            );

            System.out.println("路径替换后，原句柄仍指向最初打开的文件。");

        } finally {
            Kernel32.INSTANCE.CloseHandle(handle);
        }
    }

    private WinBase.FILE_ID_INFO readFileIdentity(WinNT.HANDLE handle) {
        Memory memory = new Memory(WinBase.FILE_ID_INFO.sizeOf());

        boolean success = Kernel32.INSTANCE.GetFileInformationByHandleEx(
                handle,
                WinBase.FileIdInfo,
                memory,
                new WinDef.DWORD(memory.size())
        );

        assertTrue(
                success,
                "读取文件身份失败，错误码：" + Kernel32.INSTANCE.GetLastError()
        );

        WinBase.FILE_ID_INFO info = new WinBase.FILE_ID_INFO(memory);
        info.read();
        return info;
    }

    private byte[] toBytes(WinBase.FILE_ID_INFO.FILE_ID_128 fileId) {
        WinDef.BYTE[] identifier = fileId.Identifier;

        byte[] result = new byte[identifier.length];

        for (int i = 0; i < identifier.length; i++) {
            result[i] = identifier[i].byteValue();
        }

        return result;
    }


    @Test
    void shouldPreventFileReplacementWhileHandleIsOpen() throws Exception {

        //验证 Windows 的共享模式（Share Mode）。重点是：打开文件时不允许其他进程删除或重命名它，能否阻止路径替换。

        Path originalPath = tempDir.resolve("protected.txt");
        Path movedPath = tempDir.resolve("protected-moved.txt");

        Files.writeString(originalPath, "protected-content");

        // 只允许其他进程读写，不允许删除或重命名
        WinNT.HANDLE handle = Kernel32.INSTANCE.CreateFile(
                originalPath.toString(),
                WinNT.GENERIC_READ,
                WinNT.FILE_SHARE_READ | WinNT.FILE_SHARE_WRITE,
                null,
                WinNT.OPEN_EXISTING,
                WinNT.FILE_ATTRIBUTE_NORMAL,
                null
        );

        assertNotEquals(
                WinBase.INVALID_HANDLE_VALUE,
                handle,
                "打开文件失败，错误码：" + Kernel32.INSTANCE.GetLastError()
        );

        try {
            // 句柄保持打开时，尝试移动文件
            assertThrows(
                    IOException.class,
                    () -> Files.move(originalPath, movedPath),
                    "不允许删除共享时，移动操作应该失败"
            );

            assertTrue(Files.exists(originalPath), "原文件应当保留");
            assertFalse(Files.exists(movedPath), "目标文件不应产生");

        } finally {
            Kernel32.INSTANCE.CloseHandle(handle);
        }

        // 关闭句柄后，移动应该成功
        Files.move(originalPath, movedPath);

        assertFalse(Files.exists(originalPath));
        assertTrue(Files.exists(movedPath));
    }

}
