package com.hmdp.controller;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import com.hmdp.dto.Result;
import com.hmdp.utils.SystemConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("upload")
public class UploadController {

    @PostMapping("blog")
    public Result uploadImage(@RequestParam("file") MultipartFile image) {
        try {
            // 获取原始文件名称
            String originalFilename = image.getOriginalFilename();
            // 生成新文件名
            String fileName = createNewFileName(originalFilename);
            // 保存文件
            image.transferTo(new File(SystemConstants.IMAGE_UPLOAD_DIR, fileName));
            // 返回结果
            log.debug("文件上传成功，{}", fileName);
            return Result.ok(fileName);
        } catch (IOException e) {
            throw new RuntimeException("文件上传失败", e);
        }
    }

    @GetMapping("/blog/delete")
    public Result deleteBlogImg(@RequestParam("name") String filename) {
        return deleteBlogImg(SystemConstants.IMAGE_UPLOAD_DIR, filename);
    }

    /**
     * 删除上传目录内的图片文件：兼容剥离前导 /imgs 前缀，校验规范路径防 ../ 穿越，并校验文件真实存在
     */
    Result deleteBlogImg(String uploadDir, String filename) {
        if (StrUtil.isBlank(filename)) {
            return Result.fail("错误的文件名称");
        }
        String normalized = filename.trim().replace('\\', '/');
        if (normalized.contains("..")) {
            return Result.fail("错误的文件名称");
        }
        // 兼容前端传入带 /imgs 前缀的相对展示路径，避免与 IMAGE_UPLOAD_DIR 重复拼接 imgs 目录
        if (normalized.startsWith("/imgs/")) {
            normalized = normalized.substring("/imgs".length());
        } else if (normalized.startsWith("imgs/")) {
            normalized = normalized.substring("imgs".length());
        }
        if (StrUtil.isBlank(normalized)) {
            return Result.fail("错误的文件名称");
        }
        try {
            File baseDir = new File(uploadDir).getCanonicalFile();
            File file = new File(baseDir, normalized).getCanonicalFile();
            Path basePath = baseDir.toPath().normalize();
            Path targetPath = file.toPath().normalize();
            if (!targetPath.startsWith(basePath) || targetPath.equals(basePath)) {
                log.warn("拦截非法文件删除路径: {}", filename);
                return Result.fail("非法文件路径");
            }
            if (file.isDirectory()) {
                return Result.fail("错误的文件名称");
            }
            if (!file.exists()) {
                log.warn("待删除图片文件不存在: {}", file.getPath());
                return Result.fail("文件不存在");
            }
            boolean deleted = FileUtil.del(file);
            if (!deleted) {
                log.warn("删除图片文件失败: {}", file.getPath());
                return Result.fail("文件删除失败");
            }
            return Result.ok();
        } catch (IOException e) {
            log.warn("解析待删除文件路径失败: {}", filename, e);
            return Result.fail("错误的文件名称");
        }
    }

    private String createNewFileName(String originalFilename) {
        // 获取后缀
        String suffix = StrUtil.subAfter(originalFilename, ".", true);
        // 生成目录
        String name = UUID.randomUUID().toString();
        int hash = name.hashCode();
        int d1 = hash & 0xF;
        int d2 = (hash >> 4) & 0xF;
        // 判断目录是否存在
        File dir = new File(SystemConstants.IMAGE_UPLOAD_DIR, StrUtil.format("/blogs/{}/{}", d1, d2));
        if (!dir.exists()) {
            dir.mkdirs();
        }
        // 生成文件名
        return StrUtil.format("/blogs/{}/{}/{}.{}", d1, d2, name, suffix);
    }
}
