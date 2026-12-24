package com.hmdp.controller;

import com.hmdp.dto.Result;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("UploadController 路径穿越与删图安全单元测试")
class UploadControllerTest {

    private final UploadController uploadController = new UploadController();

    @Test
    @DisplayName("包含 ../ 路径穿越时直接拒绝，不得删除上传目录外文件")
    void deleteBlogImg_pathTraversal_rejectedAndOutsideFilePreserved(@TempDir Path tempRoot) throws Exception {
        Path uploadDir = Files.createDirectories(tempRoot.resolve("imgs"));
        Path secretFile = tempRoot.resolve("secret.txt");
        Files.write(secretFile, "sensitive".getBytes(StandardCharsets.UTF_8));

        Result res1 = uploadController.deleteBlogImg(uploadDir.toString(), "../secret.txt");
        Result res2 = uploadController.deleteBlogImg(uploadDir.toString(), "/blogs/../../secret.txt");

        assertFalse(Boolean.TRUE.equals(res1.getSuccess()));
        assertFalse(Boolean.TRUE.equals(res2.getSuccess()));
        assertTrue(Files.exists(secretFile), "上传目录外文件不应被删除");
    }

    @Test
    @DisplayName("空白文件名或目录路径拒绝删除")
    void deleteBlogImg_blankOrDirectory_rejected(@TempDir Path tempRoot) throws Exception {
        Path uploadDir = Files.createDirectories(tempRoot.resolve("imgs"));
        Path subDir = Files.createDirectories(uploadDir.resolve("blogs"));

        Result blankRes = uploadController.deleteBlogImg(uploadDir.toString(), "  ");
        Result dirRes = uploadController.deleteBlogImg(uploadDir.toString(), "/blogs");
        Result rootRes = uploadController.deleteBlogImg(uploadDir.toString(), "/");

        assertFalse(Boolean.TRUE.equals(blankRes.getSuccess()));
        assertFalse(Boolean.TRUE.equals(dirRes.getSuccess()));
        assertFalse(Boolean.TRUE.equals(rootRes.getSuccess()));
        assertTrue(Files.exists(subDir));
    }

    @Test
    @DisplayName("上传目录内的合法图片文件允许正常删除（无 /imgs 前缀）")
    void deleteBlogImg_validFileInsideUploadDir_deletedSuccessfully(@TempDir Path tempRoot) throws Exception {
        Path uploadDir = Files.createDirectories(tempRoot.resolve("imgs"));
        Path blogDir = Files.createDirectories(uploadDir.resolve("blogs/1/2"));
        Path imgFile = blogDir.resolve("demo.jpg");
        Files.write(imgFile, "img".getBytes(StandardCharsets.UTF_8));

        Result res = uploadController.deleteBlogImg(uploadDir.toString(), "/blogs/1/2/demo.jpg");

        assertTrue(Boolean.TRUE.equals(res.getSuccess()));
        assertFalse(Files.exists(imgFile));
    }

    @Test
    @DisplayName("携带前导 /imgs 前缀时剥离重复目录并真实删除磁盘文件")
    void deleteBlogImg_withImgsPrefix_deletesActualFile(@TempDir Path tempRoot) throws Exception {
        Path uploadDir = Files.createDirectories(tempRoot.resolve("imgs"));
        Path blogDir = Files.createDirectories(uploadDir.resolve("blogs/3/4"));
        Path imgFile = blogDir.resolve("pic.jpg");
        Files.write(imgFile, "img".getBytes(StandardCharsets.UTF_8));

        Result res = uploadController.deleteBlogImg(uploadDir.toString(), "/imgs/blogs/3/4/pic.jpg");

        assertTrue(Boolean.TRUE.equals(res.getSuccess()));
        assertFalse(Files.exists(imgFile));
    }

    @Test
    @DisplayName("待删除文件不存在时返回失败，不再静默返回成功")
    void deleteBlogImg_nonExistentFile_returnsFail(@TempDir Path tempRoot) throws Exception {
        Path uploadDir = Files.createDirectories(tempRoot.resolve("imgs"));

        Result res = uploadController.deleteBlogImg(uploadDir.toString(), "/imgs/blogs/1/2/not_exist.jpg");

        assertFalse(Boolean.TRUE.equals(res.getSuccess()));
        assertEquals("文件不存在", res.getErrorMsg());
    }
}
