package com.example.filelab.controller;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class FileControllerTest {

    @Test
    void shouldRejectFilenameWithNewline() {
        FileController controller =
                new FileController(null, null, null, null);

        String result =
                controller.sanitizeOriginalName("bad\nname.pdf");

        Assertions.assertNull(result);
    }

    @Test
    void shouldRejectFilenameWithTab() {
        FileController controller =
                new FileController(null, null, null, null);

        String result =
                controller.sanitizeOriginalName("bad\tname.pdf");

        Assertions.assertNull(result);
    }


    @Test
    void shouldRemovePathTraversalFromFilename() {

        /*- ../../evil.pdf：Unix / Linux 风格的路径穿越。
        - ..\..\evil.pdf：Windows 风格的路径穿越。
        -两种输入最终都只能得到 evil.pdf，不能保留前面的目录路径。*/

        FileController controller =
                new FileController(null, null, null, null);

        String unixResult =
                controller.sanitizeOriginalName("../../evil.pdf");

        String windowsResult =
                controller.sanitizeOriginalName("..\\..\\evil.pdf");

        org.junit.jupiter.api.Assertions.assertEquals(
                "evil.pdf", unixResult
        );

        org.junit.jupiter.api.Assertions.assertEquals(
                "evil.pdf", windowsResult
        );
    }

    @Test
    void shouldRejectDotDotFilename() {
        //测试非法文件名是否被拒绝。
        FileController controller =
                new FileController(null, null, null, null);

        String result =
                controller.sanitizeOriginalName("..");

        org.junit.jupiter.api.Assertions.assertNull(result);
    }

    @Test
    void shouldRejectFilenameLongerThan255Characters() {
        //检查文件名长度限制
        FileController controller =
                new FileController(null, null, null, null);

        String longName = "a".repeat(256) + ".pdf";

        String result =
                controller.sanitizeOriginalName(longName);

        org.junit.jupiter.api.Assertions.assertNull(result);
    }

    @Test
    void shouldRejectFilenameContainingColon() {
        //测试冒号路径绕过
        FileController controller =
                new FileController(null, null, null, null);

        String result =
                controller.sanitizeOriginalName("C:evil.pdf");

        org.junit.jupiter.api.Assertions.assertNull(result);
    }



}