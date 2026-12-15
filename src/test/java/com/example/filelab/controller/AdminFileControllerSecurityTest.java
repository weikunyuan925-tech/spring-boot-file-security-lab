
package com.example.filelab.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.filelab.config.TokenInterceptor;
import com.example.filelab.config.WebConfig;
import com.example.filelab.entity.FileInfo;
import com.example.filelab.entity.SysUser;
import com.example.filelab.mapper.SysUserMapper;
import com.example.filelab.service.FileService;
import com.example.filelab.service.TokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ContextConfiguration;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ContextConfiguration(
        classes = AdminFileControllerSecurityTest.TestConfig.class
)
@WebMvcTest(AdminFileController.class)

class AdminFileControllerSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @MockitoBean
    private SysUserMapper sysUserMapper;

    @MockitoBean
    private FileService fileService;

    /**
     * 场景一：未登录用户不能访问管理员接口
     */
    @Test
    void shouldRejectRequestWithoutToken() throws Exception {

        mockMvc.perform(get("/api/admin/files"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    /**
     * 场景二：普通用户不能访问管理员接口
     */
    @Test
    void shouldRejectNormalUser() throws Exception {

        Long userId = 1001L;

        SysUser user = new SysUser();
        user.setId(userId);
        user.setRole("USER");

        when(sysUserMapper.selectById(userId))
                .thenReturn(user);

        String token = tokenService.createToken(userId);

        mockMvc.perform(get("/api/admin/files")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    /**
     * 场景三：管理员可以正常访问管理员接口
     */
    @Test
    void shouldAllowAdminUser() throws Exception {

        Long userId = 1002L;

        SysUser admin = new SysUser();
        admin.setId(userId);
        admin.setRole("ADMIN");

        when(sysUserMapper.selectById(userId))
                .thenReturn(admin);

        Page<FileInfo> page = new Page<>(1, 10);

        when(fileService.pageAll(1, 10))
                .thenReturn(page);

        String token = tokenService.createToken(userId);

        mockMvc.perform(get("/api/admin/files")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Configuration(proxyBeanMethods = false)
    @Import({
            AdminFileController.class,
            WebConfig.class,
            TokenInterceptor.class,
            TokenService.class
    })
    static class TestConfig {
    }

}
