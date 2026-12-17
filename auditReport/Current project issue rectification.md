# Spring Boot 文件安全项目阶段性审计总结

## 1. 审计范围

本轮审计围绕 Spring Boot 文件安全学习项目展开，主要覆盖：

- 用户注册、登录与 Token 认证。
- 用户权限控制及管理员权限控制。
- 文件上传、列表、下载和删除。
- 文件名、扩展名和文件内容校验。
- 文件系统路径与符号链接安全。
- 数据库与磁盘文件的一致性。
- 分页查询与接口输入校验。
- 并发请求及异常处理。

## 2. 基本信息

- 项目：spring-boot-file-security-lab
- 测试环境：本地 Spring Boot + MySQL + Postman + JMeter
- 审计日期：2026/10/31-2026/11/04
- 代码版本或 Git Commit：2fdb51f
- 测试人员：ikun

## 3. 已完成整改的主要问题

包括注册输入校验、用户名重复注册并发处理、登录响应时间差异、登录失败记录清理、用户列表分页以及普通用户文件列表分页等。

## 4. 已知限制

Token 和登录失败记录目前使用单机内存存储，尚未实现多实例共享。文件系统和数据库属于独立资源，应用崩溃或断电时仍可能产生数据不一致。

## 5. 尚未解决的安全问题

文件删除接口已复现检查与使用之间的 TOCTOU 竞争问题。当前路径校验和符号链接防护降低了部分风险，但尚不能保证检查与文件移动操作之间始终操作同一个文件对象。

## 6. 当前结论

本项目已经完成多个核心接口的安全整改和动态测试，具备用户身份验证、文件所有权校验、上传文件类型限制、文件路径校验、分页查询及统一异常处理等基础安全能力。

目前，注册、登录、普通用户文件操作、用户列表分页和普通用户文件列表分页等功能已完成相应整改及部分动态验证。

但项目仍存在以下需要持续处理的问题：

1. 文件删除流程已复现 TOCTOU 竞争风险，尚未完全解决检查与文件移动之间的对象一致性问题。
2. 文件系统与数据库属于两个独立资源，应用崩溃或断电时仍可能产生数据不一致。
3. Token 和登录失败记录仍采用单机内存存储，暂不支持多实例共享。
4. 管理员全部文件列表功能仍需完成权限控制、分页及 DTO 数据最小化回归测试。

因此，本阶段审计结论为：**项目已完成多个核心安全问题的整改，但仍处于持续整改和验证阶段，不能认定全部安全问题已经解决。**

本总结仅反映当前项目已实施和已测试的功能，不代表项目已经通过完整的 OWASP ASVS 或其他正式安全标准认证。

## 7. 具体安全问题与整改记录

### A01：上传失败时可能留下磁盘文件

- 代码文件和方法：FileController.java

- 复现条件：在FileController.java中

- ```java
  file.transferTo(savedPath);后加入运行异常抛出
  // 仅用于本地复现 模拟数据库保存失败
  throw new RuntimeException("A01-TEST-DB-INSERT-FAILED");*/
  后检查数据库，未插入数据，但是savepath下已保存文件。
  ```

- 可能影响：导致数据库数据和实际文件有出入。

- 修复建议：统一管理上传方法，将上传逻辑并入到service层。在fileservice中加入storeUploadedFile方法，统一管理。各自的异常各自管理。
  项目中每个类别做的事情

  `FileController`：接收 HTTP 请求、校验上传参数、返回接口响应。

  `FileService`：执行文件存储、数据库记录保存，以及失败后的文件清理。

  `FileInfoMapper`：负责数据库操作。

- 复测方法：

- ```java
  在保存时抛出该异常
  throw new IllegalStateException(
          "A01-TEST-DB-INSERT-FAILED"
  );
  后检查数据库，savepath下有无数据
  ```

- 状态：文件系统和数据库是两个独立的资源，Service 把逻辑放在一起，并不代表它们天然具有原子性。当前方案能处理应用捕获到的保存异常，但无法保证进程崩溃或断电时绝无孤儿文件；后续可以再增加定期清理任务。



### A02：注册接口的输入校验不完整

- 代码文件和方法：SysUserController.java

- 复现条件：发现问题，

  1.用户名最大长度未与数据库 `username` 列保持一致。

  2.密码长度未设置合理上限。

  3.未明确密码最低长度要求。

  4.未使用 Bean Validation（例如 `@NotBlank`、`@Size`）统一校验请求 DTO。

- 可能影响：

- 修复建议：已在注册请求 DTO 中引入 Bean Validation（`@Valid`、`@Size`），统一校验用户名及密码的长度和空白输入；补充 BCrypt 输入字节长度限制，`@Valid`、`@Size`负责通用请求校验，字节检查负责 BCrypt 特有的限制；由全局异常处理器统一返回 HTTP 400；保留数据库用户名唯一约束作为并发场景下的数据完整性保障。

- 复测方法：

  | 编号       | 测试输入                                    | 结果     |
  | ---------- | ------------------------------------------- | -------- |
  | REG-VAL-01 | 用户名为空                                  | HTTP 400 |
  | REG-VAL-02 | 用户名全部为空格                            | HTTP 400 |
  | REG-VAL-03 | 用户名长度为 64 个字符                      | 成功注册 |
  | REG-VAL-04 | 用户名长度为 65 个字符                      | HTTP 400 |
  | REG-VAL-05 | 密码长度为 11 个字符                        | HTTP 400 |
  | REG-VAL-06 | 密码长度为 12 个字符，且不超过 72 字节      | 成功注册 |
  | REG-VAL-07 | 密码为 73 个 ASCII 字符                     | HTTP 400 |
  | REG-VAL-08 | 密码字符数不超过 72，但 UTF-8 字节数超过 72 | HTTP 400 |
  | REG-VAL-09 | 注册一个已经存在的用户名                    | HTTP 409 |

- 状态：已整改。



### A03：通用异常处理尚未覆盖

- 代码文件和方法：GlobalExceptionHandler.java

- 复现条件：打开一个不存在的地址/api/123，返回，notfound，没有进行统一管理；打开一个测试地址/api/audit-test/exception，返回 "status": 500, "error": "Internal Server Error" , "path": "/api/audit-test/exception"没有进行统一管理

- 可能影响：暴露不该暴露的系统信息，不便于管理异常情况。

- 修复建议：在GlobalExceptionHandler.java增加

  ```java
  @ExceptionHandler(NoResourceFoundException.class)
  public ResponseEntity<Result> handleNoResourceFound(
          NoResourceFoundException e) {
  return ResponseEntity
          .status(HttpStatus.NOT_FOUND)
          .body(Result.error(404, "请求的资源不存在"));
  }       
  @ExceptionHandler(Exception.class) //兜底异常返回
  public ResponseEntity<Result> handleGeneralException(Exception e) {
      log.error("发生未处理的服务端异常", e);
  
      return ResponseEntity
              .status(HttpStatus.INTERNAL_SERVER_ERROR)
              .body(Result.error(500, "服务器内部错误，请稍后重试"));
  }
  ```

- 复测方法：

  | 测试请求                                                     | 结果                                   |
  | ------------------------------------------------------------ | -------------------------------------- |
  | 一个实际不存在的接口  GET /api/this-route-does-not-exist     | HTTP 404，"请求的资源不存在"           |
  | 一个实际存在、但会触发未处理异常的接口（/api/audit-test/exception） | HTTP 500，"服务器内部错误，请稍后重试" |
  | post http://localhost:8080/api/file/upload，文件超过大小     | HTTP 413 ，"文件大小超过限制"          |

- 状态：专用异常仍返回预期状态码；未处理异常返回 HTTP 500；响应中不包含 SQL、服务器路径、异常堆栈等内部细节。



### A04：Token 和登录限流是单机内存方案

- 代码文件和方法：TokenService.java/LoginAttemptService.java

- 可能影响：当前都使用 `ConcurrentHashMap` 保存状态。

- 限制：1.应用重启后，已签发的 Token 和登录失败计数都会丢失。

  ​           2.如果部署多个应用实例，每个实例的 Token 和失败计数互不共享。

- 状态：目前阶段先保留，后续再考虑使用共享存储管理会话和限流状态。暂缓处理，当前版本明确接受该项限制



### A05：文件删除的磁盘与数据库一致性

- 代码文件和方法：FileController.java


- 可能影响：磁盘文件删除与数据库记录删除是两个独立操作，缺少失败补偿机制，数据库删除失败时可能出现数据库记录仍存在但磁盘文件已经丢失的情况。


- 修复建议：文件删除操作增加隔离目录和失败补偿机制。删除数据库记录前先将文件移动到隔离目录；数据库删除失败时尝试恢复原文件；数据库删除成功后清理隔离文件。同时增加路径校验、普通文件检查及并发删除测试。

  ```java
  //删除逻辑
  Path filePath;
  Path quarantinePath;
      try {
          // 获取上传目录和隔离目录
          Path uploadRoot = fileStorageConfig.getUploadRoot().toRealPath();
          Path quarantineRoot = fileStorageConfig.getQuarantineRoot().toRealPath();
          // 规范化数据库中的文件路径
          filePath = Paths.get(fileInfo.getFilePath()).toAbsolutePath().normalize();
          // 检查文件路径是否位于上传目录内
          if (filePath.equals(uploadRoot) || !filePath.startsWith(uploadRoot)) {    
              return Result.failure(400, "非法文件路径");
          }
          // 检查文件是否存在，不跟随符号链接
          if (!Files.exists(filePath, LinkOption.NOFOLLOW_LINKS)) {
              return Result.failure(404, "磁盘文件不存在");
          }
          // 拒绝符号链接及非普通文件
          if (Files.isSymbolicLink(filePath) || !Files.isRegularFile(filePath, LinkOption.NOFOLLOW_LINKS)) {
              return Result.failure(400, "目标文件类型不合法");
          }
          // 再次确认文件真实路径位于上传目录内
          Path realFilePath = filePath.toRealPath();
          if (!realFilePath.startsWith(uploadRoot)) {
              return Result.failure(400, "非法文件路径");
          }
          // 检查隔离目录不能位于上传目录内部
          if (quarantineRoot.startsWith(uploadRoot)) {    
              return Result.failure(500, "文件存储配置错误");
          }
          // 生成随机隔离文件名
          quarantinePath = quarantineRoot.resolve(UUID.randomUUID() + ".tmp");
          // 先将原文件移动到隔离目录，核心操作Files.move
          try {
              Files.move(filePath, quarantinePath, StandardCopyOption.ATOMIC_MOVE);
          } catch (AtomicMoveNotSupportedException e) {
              return Result.failure(500, "文件暂存失败");
          }
          // 删除数据库记录
          int rows;
          try {
              rows = fileService.deleteOwnedFile(id, userId);
          } catch (RuntimeException dbException) {
              // 数据库操作异常，尝试恢复原文件
              restoreFile(quarantinePath, filePath);
              return Result.failure(500, "数据库删除失败");
          }
          // 检查数据库删除结果
          if (rows != 1) {
              // 数据库没有成功删除记录，恢复原文件
              boolean restored = restoreFile(quarantinePath, filePath);
              if (!restored) {
                  return Result.failure(500, "删除失败，文件已暂存，需人工恢复");
              }
              return Result.failure(500, "数据库记录删除失败");
          }
          // 数据库删除成功，清理隔离文件
          try {
              Files.deleteIfExists(quarantinePath);
          } catch (IOException cleanupException) { 
               log.error("数据库记录已删除，但隔离文件清理失败，fileId={}, quarantinePath={}",id,quarantinePath,cleanupException);
          }
          return Result.success("文件删除成功");
      } catch (InvalidPathException e) {
          return Result.failure(400, "文件路径不合法");
      } catch (IOException e) {
          return Result.failure(500, "文件删除失败");
      }
  }
  //将隔离目录中的文件恢复到原始位置。
  private boolean restoreFile(Path quarantinePath, Path originalPath) {
      try {
          // 隔离文件不存在，无法恢复
          if (!Files.exists(quarantinePath, LinkOption.NOFOLLOW_LINKS)) {   
              return false;
          }
          // 原始位置已经存在文件时，不覆盖
          if (Files.exists(originalPath, LinkOption.NOFOLLOW_LINKS)) {
              return false;
          }
          // 使用原子移动恢复文件
          Files.move(quarantinePath, originalPath, StandardCopyOption.ATOMIC_MOVE);
          return true;
      } catch (IOException e) {
          return false;
      }
  }
  ```

- 复测方法：

- | 编号   | 测试步骤                                                     | 结果                                                         |
  | ------ | ------------------------------------------------------------ | ------------------------------------------------------------ |
  | DEL-01 | 用户 A 上传文件，再删除自己的文件                            | 成功，临时文件区有文件，后面数据库，临时区，原文件区均删除   |
  | DEL-02 | 用户 A 尝试删除用户 B 的文件                                 | 返回 404，文件和数据库记录均保留                             |
  | DEL-03 | 删除不存在的文件 ID                                          | 返回 404，文件不存在                                         |
  | DEL-04 | 手动删除磁盘文件，再调用删除接口                             | 返回404，数据库存在文件记录，但磁盘文件不存在，fileId=51, path=C:\Users\***\filelab-uploads\*.pdf |
  | DEL-05 | 模拟数据库删除失败，<br />步骤：1.开发环境临时修改 FileService.deleteOwnedFile()，让它返回 0；<br />2.调用删除接口。 | 返回500，数据库删除失败，文件恢复成功，原始路径：C:\Users\***\filelab-uploads\*.pdf |
  | DEL-06 | 修改数据库文件路径，使其指向上传目录外                       | 返回400，拒绝删除非法路径文件，fileId=51, userId=**, path=C:\Users\8888\Desktop\素材库\图片1.png |
  | DEL-07 | 模拟隔离文件清理失败<br />步骤：1.在删除临时文件中Files.deleteIfExists(quarantinePath)后直接抛出异常来主动模拟隔离文件清理失败，throw new IOException("DEL-07-TEST-CLEANUP-FAILED");  <br />2.后调用删除接口。 | 数据库记录已删除，但隔离文件清理失败，fileId=51, quarantinePath=C:\Users\2222\filelab-quarantine\666.tmp |
  | DEL-08 | 两个请求同时删除同一个文件<br />步骤：使用Apache JMeter测试并发，第一步：创建测试计划，打开 JMeter 后：「测试计划」「线程组」，在右侧设置：线程数（用户数）2，Ramp-Up 时间（秒）1，循环次数1<br />第二步：添加同步定时器，为了尽量让两个请求同时发出：「线程组」「添加」→「定时器」→「同步定时器」，模拟用户组的数量2，超时时间（毫秒）5000<br />第三步：添加 HTTP 请求，「线程组」「添加」→「取样器」→「HTTP 请求」，名称：DEL-08-并发删除，协议：http，服务器名称或 IP：localhost，端口号：8080，方法：DELETE，路径：/api/file/文件ID<br />第四步：配置 Authorization 请求头，「线程组」「添加」→「配置元件」→「HTTP 信息头管理器」。添加一行：Authorization `Bearer 有效Token`<br />第五步：添加结果查看器，「线程组」，选择「添加」→「监听器」→「察看结果树」。再添加一个「汇总报告」，方便查看两个请求的结果。<br />第六步：执行测试，点击 JMeter 上方绿色三角形「启动」。 | 两个请求同时删除同一个文件，只有一个请求返回成功；另一个请求返回明确的失败结果；最终数据库记录和原始文件均不存在 |

- 状态：文件删除操作增加隔离目录和失败补偿机制。删除数据库记录前先将文件移动到隔离目录；数据库删除失败时尝试恢复原文件；数据库删除成功后清理隔离文件。同时增加路径校验、普通文件检查及并发删除测试。




### A06：注册接口存在并发竞态

- 代码文件和方法：SysUserController.java

- 复现条件：同时并发注册时，同一信息，成功的返回200，未成功注册返回500，未处理的服务器错误。

- 可能影响：重复用户数据，或并发请求触发未处理数据库异常。

- 修复建议：

  1.数据库唯一索引： 最终防线，保证并发情况下也不能出现重复用户名。

  2.应用层捕获重复键异常： 将并发导致的插入失败转换成明确的重复用户名响应，而不是 500。

```java
在这个查询之后进行捕获异常DuplicateKeyException，转换成稳定的HTTP=409业务响应，避免并发情况下直接返回未处理的服务器错误。
SysUser existingUser = sysUserMapper.selectOne(
    Wrappers.<SysUser>lambdaQuery()
        .eq(SysUser::getUsername, username)
);
if (existingUser != null) {
    return Result.error(409, "用户名已存在");
}
// 保存到数据库
try {
    sysUserMapper.insert(user);
} catch (DuplicateKeyException e) {
    // 并发注册时，另一个请求可能已经插入相同用户名
    return Result.error(409, "用户名已存在");
}
// 返回结果
return Result.success("注册成功");
```

- 复测方法：JMeter 两个并发请求注册同一用户名

步骤：

第一步：创建测试计划，打开 JMeter 后：「测试计划」「线程组」，在右侧设置：线程数（用户数）2，Ramp-Up 时间（秒）1，循环次数1

第二步：添加同步定时器，为了尽量让两个请求同时发出：「线程组」「添加」→「定时器」→「同步定时器」，模拟用户组的数量2，超时时间（毫秒）5000

第三步：添加 HTTP 请求，「线程组」「添加」→「取样器」→「HTTP 请求」，名称：请求注册同一用户名，协议：http，服务器名称或 IP：localhost，端口号：8080，方法：POST，路径：/api/user/register，请求体：

```
{
  "username": "race_test_001",
  "password": "TestPassword123"
}
```

第四步：配置 Content-Type，不然无法识别json，「线程组」「添加」→「配置元件」→「HTTP 信息头管理器」。添加一行：Content-Type `application/json`

第五步：添加结果查看器，「线程组」，选择「添加」→「监听器」→「察看结果树」。再添加一个「汇总报告」，方便查看两个请求的结果。

第六步：执行测试，点击 JMeter 上方绿色三角形「启动」。

结果：

| 检查项     | 结果                     |
| ---------- | ------------------------ |
| 请求 A     | 注册成功                 |
| 请求 B     | 用户名已存在，业务码 409 |
| 数据库记录 | 只有一条 `race_test_001` |
| 数据库密码 | BCrypt 哈希值，不是明文  |
| 应用日志   | 不出现未处理的重复键异常 |

- 状态：通过。



### A07：登录接口中，对于不存在的用户，程序不会执行 BCrypt 校验；对于存在的用户，会执行 BCrypt 校验。这可能产生响应时间差异。

- 代码文件和方法：SysUserController.java

- 复现条件：于不存在的用户，程序不会执行 BCrypt 校验；对于存在的用户，会执行 BCrypt 校验。这可能产生响应时间差异。

- 可能影响：降低基于响应时间的账号枚举风险。

- 修复建议：对不存在的用户名也执行一次密码校验


```java
//固定一个哈希值
private static final String DUMMY_PASSWORD_HASH
    = "******"
// 用户存在：使用数据库中的密码哈希；用户不存在：使用固定 BCrypt 哈希
        String passwordHash = (user != null) ? user.getPassword() : DUMMY_PASSWORD_HASH;
// 无论用户是否存在，都执行一次 BCrypt 校验
        boolean passwordMatches = passwordEncoder.matches(request.getPassword(),passwordHash);
```

- 复测方法：JMeter 响应时间对比。

  用JMeter测试修改前后对于不存在的用户相应时间

  修改后，响应时间普遍在60毫秒左右响应完成，

  ![](../picture/9.png)![](../picture/10.png)![](../picture/11.png)![](../picture/12.png)

  测试存在用户，密码错误的响应时间60-70毫秒响应

  ![](../picture/13.png)![](../picture/14.png)![](../picture/15.png)![](../picture/16.png)

  修改前：响应时间普遍在几毫秒响应完成

  ![](../picture/17.png)![](../picture/18.png)![](../picture/19.png)![](../picture/20.png)

- 状态：通过（本轮动态复测）。



### A08：登录失败记录缺少独立的定期清理机制

- 代码文件： LoginAttemptService.java

- 复现条件：1.使用测试账号连续登录失败，生成失败记录。--->2.等待记录过期。--->3.不再使用该账号发登录请求。---->检查内存Map，过期记录仍然存在。

- 可能影响： 长期运行时，持续产生且不再被访问的过期记录可能残留在内存中，造成不必要的内存占用。

- 修复建议：1.保留登录成功后的记录清理机制，保留请求时的惰性过期检查，增加定时清理任务，周期性删除已经过期的失败记录，明确失败记录和登录锁定状态的过期时间语义，避免误删有效限制记录。

- ```java
  // 普通失败记录保留时间：30 分钟
  private static final long RECORD_EXPIRE_MILLIS = 30 * 60 * 1000L;
  // 登录成功后清除失败记录。
      public void recordSuccess(String username, String ip) {
          attempts.remove(buildKey(username, ip));
      }
  // 每隔 1 分钟自动清理过期记录。
          @Scheduled(fixedDelay = 60000)
          public void cleanupExpiredAttempts() {
              long now = System.currentTimeMillis();
              attempts.forEach((key, record) -> {
                  synchronized (record) {
                      boolean lockExpired = record.lockUntil > 0 && now >= record.lockUntil;
                      boolean recordExpired = record.lockUntil == 0 && now - record.lastFailureTime >= RECORD_EXPIRE_MILLIS;
                      if (lockExpired || recordExpired) {
                          attempts.remove(key, record);
                      }
                  }
              });
          }
  // 登录失败记录。
          private static class AttemptRecord {
              private int failures;
              private long lockUntil;
              private long lastFailureTime;
          }
  ```

- 复测方法：使用测试账号生成失败记录，等待记录过期，在不再次发起登录请求的情况下，检查定时清理任务是否能够删除对应记录。

| 编号           | 测试内容                                | 结果                          |
| -------------- | --------------------------------------- | ----------------------------- |
| LOGIN-CLEAN-01 | 登录失败 3 次                           | 记录失败次数为 3              |
| LOGIN-CLEAN-02 | 登录成功                                | 对应记录被清除                |
| LOGIN-CLEAN-03 | 连续失败 5 次                           | 锁定 30秒 （先将锁定改为30s） |
| LOGIN-CLEAN-04 | 锁定期未结束                            | 返回 HTTP 429                 |
| LOGIN-CLEAN-05 | 锁定期结束                              | 记录自动清除                  |
| LOGIN-CLEAN-06 | 普通失败记录超过45秒（先将定时改为45s） | 定时任务自动清除              |
| LOGIN-CLEAN-07 | 多个账号同时产生失败记录                | 不同记录互不影响              |

- 状态：通过（本轮动态复测）。



### A9：管理员用户列表接口缺少分页限制

- 代码文件：SysUserController.java — list()

- 复现条件：原账户列表接口一次性查询并返回全部用户记录，没有限制单次查询的数据量。

- 可能影响： 用户数量增加后，数据库查询和应用内存消耗可能增大。响应数据量过大，增加网络传输和接口处理开销。攻击者可能通过频繁调用接口增加服务器资源消耗。

- 修复建议：使用MyBatis-Plus分页查询。增加page和size参数。限制每页最大记录数为100。使用DTO返回数据，避免泄露密码哈希等敏感字段。

  ```java
  //pom文件加依赖
  <!-- MyBatis-Plus 分页插件依赖 -->
  <dependency>
      <groupId>com.baomidou</groupId>
      <artifactId>mybatis-plus-jsqlparser</artifactId>
      <version>3.5.9</version>
  </dependency>
  //config中添加MybatisPlusConfig.java
  @Configuration
  public class MybatisPlusConfig {
      @Bean
      public MybatisPlusInterceptor mybatisPlusInterceptor() {
          MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
          PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.MYSQL);
          // 防止查询超过最大页数
          pagination.setMaxLimit(100L);
          interceptor.addInnerInterceptor(pagination);
          return interceptor;
      }
  }
  //SysUserController.java增加分页查询逻辑
  @GetMapping("/list")
  public Result<Map<String, Object>> listUsers(@RequestParam(defaultValue = "1") long page,@RequestParam(defaultValue = "10") long size,HttpServletRequest request) {
      // 1. 获取当前登录用户 ID
      Long userId = (Long) request.getAttribute("userId");
      if (userId == null) {
          return error(401, "未登录或登录已失效");
      }
      // 2. 检查管理员权限
      SysUser currentUser = sysUserMapper.selectById(userId);
      if (currentUser == null || !"ADMIN".equals(currentUser.getRole())) {
          return error(403, "无权访问");
      }
      // 3. 检查分页参数
      if (page < 1 || size < 1 || size > 100) {
          return error(400, "分页参数不合法");
      }
      // 4. 执行分页查询
      Page<SysUser> pageRequest = new Page<>(page, size);
      Page<SysUser> userPage = sysUserMapper.selectPage(pageRequest,Wrappers.<SysUser>lambdaQuery().orderByDesc(SysUser::getId));
      // 5. 转换为安全 DTO
      List<CurrentUserResponse> records = userPage.getRecords().stream().map(user -> new CurrentUserResponse(user.getId(),user.getUsername(),user.getRole(),user.getCreateTime())).toList();
      // 6. 返回分页结果
      Map<String, Object> data = new HashMap<>();
      data.put("records", records);
      data.put("current", userPage.getCurrent());
      data.put("size", userPage.getSize());
      data.put("total", userPage.getTotal());
      data.put("pages", userPage.getPages());
      return Result.success("查询成功", data);
  }
  ```

- 复测方法：使用Postman测试正常分页、非法分页参数、超出最大分页数量以及普通用户越权访问。

  | 编号       | 测试内容                                                     | 结果                                                         |
| :--------- | ------------------------------------------------------------ | ------------------------------------------------------------ |
  | userpage01 | 用admin用户访问userlist接口，<br />get http://localhost:8080/api/user/list?page=1&size=1 | {"code": 200,"message": "查询成功","data": {"current": 1,"total": 6,"pages": 6,"size": 1,"records": [{"id": xxx,"username": "QQ","role": "USER"}, |
| userpage02 | 用admin用户qq访问userlist接口，<br />get http://localhost:8080/api/user/list?page=1&size=10000 <br />get http://localhost:8080/api/user/list?page=0&size=10 | "code": 400,"message": "分页参数不合法"                      |
  | userpage03 | 用普通用户qq访问userlist接口，<br />get http://localhost:8080/api/user/list?page=1&size=10 | "code": 403,"message": "无权查看用户列表"                    |

- 状态：通过。



### A10：用户文件列表接口缺少分页限制

- 代码文件：FileController.java

- 复现条件：原用户文件列表接口一次性查询并返回全部用户文件记录，没有限制单次查询的数据量。

- 可能影响： 用户文件数量增加后，数据库查询和应用内存消耗可能增大。响应数据量过大，增加网络传输和接口处理开销。攻击者可能通过频繁调用接口增加服务器资源消耗。

- 修复建议：使用MyBatis-Plus分页查询。增加page和size参数。限制每页最大记录数为100。使用DTO返回数据，避免泄露密码哈希等敏感字段。

  ```java
  //pom文件加依赖，前面A09已添加
  
  //config中添加MybatisPlusConfig.java，A09已添加
  
  //FileController.java增加分页查询逻辑
  @GetMapping("/list")
      public Result<Map<String, Object>> list(@RequestAttribute("userId") Long userId,@RequestParam(defaultValue = "1") long page,@RequestParam(defaultValue = "10") long size) {
  // 校验分页参数
          if (page < 1) { return Result.error(400, "页码必须大于等于1");
          }
          if (size < 1 || size > 100) { return Result.error(400, "每页数量必须在1到100之间");
          }
          // 根据当前登录用户 ID 查询，不接受客户端传入 userId
          Page<FileInfo> result = fileService.listByUserId(userId, page, size);
          // 将数据库实体转换为对外 DTO
          List<FileListItemDTO> records = result.getRecords().stream().map(file -> new FileListItemDTO(file.getId(),file.getOriginalName(),file.getFileSize(),file.getContentType(),file.getCreateTime())).toList();
          // 分页响应数据
          Map<String, Object> data = new HashMap<>();
          data.put("records", records);
          data.put("current", result.getCurrent());
          data.put("size", result.getSize());
          data.put("total", result.getTotal());
          data.put("pages", result.getPages());
          return Result.success("查询成功", data);
      }
  ```

- 复测方法：使用Postman测试正常分页、非法分页参数、超出最大分页数量以及普通用户越权访问。

  | 编号       | 测试内容                                                     | 结果                                                         |
  | :--------- | ------------------------------------------------------------ | ------------------------------------------------------------ |
  | filepage01 | 用qq用户访问filelist接口，<br />get http://localhost:8080/api/file/list?size=2&page=5 | { "code": 200,"message": "查询成功",  "data": {    "current": 5,    "total": 11,  "pages": 6,  "size": 2, "records": [{"id": 49,"fileName": "VCG41N990985128.jpg", "fileSize": 1017149,"contentType": "image/jpeg","createTime": "2026-10-30T19:37:24" },{"id": 48,        "fileName": "图片1.png","fileSize": 1719293,"contentType": "image/png","createTime": "2026-10-30T19:37:06"}]}} |
  | filepage02 | 用qq用户访问filelist接口，<br />get http://localhost:8080/api/file/list?size=2000&page=1<br /> get http://localhost:8080/api/file/list?size=-1&page=1 | {"code": 400,"message": "每页数量必须在1到100之间","data": **null**} |

- 状态：通过。



### A11：统一管理物理路径

- 代码文件：FileController.java

- 可能影响：

  1.上传根目录直接使用 FileStorageConfig.getUploadRoot() 返回的配置路径，没有统一解析为真实路径，可能导致上传目录本身为符号链接（配置的上传目录看起来是一个文件夹，但它实际上只是一个“指向另一个文件夹的快捷路径”）时，路径比较结果不一致。

  2.下载接口没有明确拒绝文件本身为符号链接的情况。

  3.使用 FileSystemResource 根据路径延迟打开文件，文件检查与实际读取之间存在 TOCTOU 风险。

- 修复建议：

  1. 在 FileStorageConfig 初始化阶段创建目录，并通过 toRealPath() 解析上传目录和隔离目录。

     ```java
     // 将配置字符串转换为绝对路径并规范化
     Path configuredUploadRoot = Path.of(uploadDir).toAbsolutePath().normalize();
     Path configuredQuarantineRoot = Path.of(quarantineDir).toAbsolutePath().normalize();
     // 创建目录
     Files.createDirectories(configuredUploadRoot);
     Files.createDirectories(configuredQuarantineRoot);
     // 解析真实路径 如果目录自身是符号链接，这里会解析到实际目标目录
     this.uploadRoot = configuredUploadRoot.toRealPath();
     this.quarantineRoot = configuredQuarantineRoot.toRealPath();
     ```

  2. 下载时检查文件路径、真实路径及上传目录边界。明确拒绝符号链接，并使用 NOFOLLOW_LINKS 打开文件。

     ```java
     //download接口
     //获取已经解析为真实路径的上传目录
     Path rootPath = fileStorageConfig.getUploadRoot();
     //获取数据库中的文件路径
     Path storedPath = Paths.get(fileInfo.getFilePath()).toAbsolutePath().normalize();
     //明确拒绝文件本身是符号链接的情况
                 if (Files.isSymbolicLink(storedPath)) {
                     log.warn("拒绝下载符号链接文件，fileId={}, userId={}", fileId, userId);
                     return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Result.failure(404, "文件不存在"));
                 }
                 // 解析文件真实路径
                 Path realFilePath = storedPath.toRealPath();
                 // 检查真实路径必须位于上传目录内
                 if (realFilePath.equals(rootPath) || !realFilePath.startsWith(rootPath)) {
                     return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Result.failure(404, "文件不存在"));
                 }
                 // 检查是否为普通文件，不跟随最终路径上的符号链接
                 if (Files.isSymbolicLink(realFilePath) || !Files.isRegularFile(realFilePath, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(realFilePath)) { 
                  return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Result.failure(404, "文件不存在"));
                 }
     ```

  3. 使用 FileChannel 获取文件句柄，通过 InputStreamResource 返回已打开的文件流，减少检查与使用之间的竞争窗口。

     ```
     // 准备下载文件名
     String downloadName = fileInfo.getOriginalName();
                 if (downloadName == null || downloadName.isBlank()) {
                     downloadName = "download";
                 }
                 String disposition = ContentDisposition.attachment().filename(downloadName,StandardCharsets.UTF_8).build().toString();
                 //通过 NOFOLLOW_LINKS 打开文件，拒绝打开最终路径上的符号链接
                 FileChannel channel = FileChannel.open(realFilePath, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
                 long contentLength;
                 try {
                     // 从已经打开的文件句柄获取文件大小
                     contentLength = channel.size();
                 } catch (IOException e) {
                     channel.close();
                     throw e;
                 }
                 //  使用已经打开的文件句柄构建资源
                 InputStreamResource resource = new InputStreamResource(Channels.newInputStream(channel));
                 // 13. 返回文件
                 // 响应发送使用已经打开的文件句柄，不再重新按路径打开
                 return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).header(HttpHeaders.CONTENT_DISPOSITION, disposition).contentLength(contentLength).body(resource);
     ```

  4. 删除接口同步采用真实路径进行目录归属校验。

- 复测方法：

- | 编号    | 测试场景                                                     | 结果                                                         |
  | ------- | ------------------------------------------------------------ | ------------------------------------------------------------ |
  | PATH-01 | 上传目录本身配置为指向实际目录的符号链接（快捷方式）         | 初始化成功，合法文件可以正常下载                             |
  | PATH-02 | 正常上传文件并下载                                           | HTTP 200，文件内容正确                                       |
  | PATH-03 | 下载数据库记录的文件路径指向上传目录之外                     | HTTP 404，文件不存在                                         |
  | PATH-04 | 下载数据库记录指向上传目录内的符号链接文件                   | HTTP 404，文件不存在                                         |
  | PATH-05 | 下载数据库记录指向普通目录而不是文件                         | HTTP 404，文件不存在                                         |
  |         | <img src="../picture/21.png" style="zoom:200%;" />           |                                                              |
  | PATH-06 | 检查文件时删除或替换文件<br />先在delete接口的Files.move()，打下断点，随后运行删除接口，删除 race-test.pdf<br />1.文件被删除<br />T1：程序检查 race-test.pdf，文件存在。 <br />T2：程序检查文件是普通文件。<br />T3：程序确认文件位于上传目录。 <br />T4：另一个进程删除 race-test.pdf。即模拟删除文件，自行将文件删除 <br />T5：程序执行 Files.move()。<br />2.文件被替换<br />T1：程序检查 race-test.pdf，是正常文件。<br />T2：程序完成路径校验。 <br />T3：另一个进程将原文件改名。使用powershell<br />$path = "C:\Users\2222\filelab-uploads\xxxc.jpg"<br/>Move-Item $path "$path.bak"<br/>Set-Content -Path $path -Value "replacement test content" <br />T4：另一个进程创建一个新创建的替换文件 race-test.pdf，原文件为xx.bak。 <br />T5：程序执行 Files.move()。 | 1.返回http500，文件删除失败，文件删除过程中发生磁盘操作异常，fileId=60, userId=21122030xxxxx33<br />2.数据库记录删除，原文件留下xx.bak，发现 TOCTOU 风险 |
  | PATH-07 | 删除普通文件                                                 | 正常完成                                                     |

- 状态：当前实现降低了最终文件组件的符号链接及 TOCTOU 风险，但尚不能保证完全消除父目录组件被并发替换的风险。



### A12：管理员文件列表接口的权限控制与数据最小化

- 代码文件： AdminFileController.java、FileService.java、AdminFileListItemDTO.java，GET /api/admin/files

- 复现条件：

  1. 使用管理员账号登录，访问管理员文件列表。
  2. 使用普通用户账号访问相同接口。
  3. 不携带Token或使用失效Token访问。
  4. 检查返回的文件信息是否包含服务器物理路径、内部存储名称等信息。
  5. 测试分页参数是否受到限制。

- 可能影响： 如果接口未正确验证管理员角色，普通用户可能越权查询其他用户的文件信息。若直接返回FileInfo数据库实体，还可能泄露内部存储路径和其他不必要的信息。

- 修复建议：增加AdminFileController.java

  1. 从经过 TokenInterceptor 验证的请求属性中获取当前用户 ID。
  2. 从数据库查询当前用户角色，只有 ADMIN 可以访问。
  3. 使用 MyBatis-Plus 分页查询，限制每页最多 100 条。
  4. 使用 AdminFileListItemDTO 返回必要信息。
  5. 通过 userId 关联查询用户名，避免暴露内部文件路径和存储文件名。

- 复测方法：

  | 编号          | 测试内容                                                     | 结果                                                         |
  | ------------- | ------------------------------------------------------------ | ------------------------------------------------------------ |
  | ADMIN-FILE-01 | ADMIN 查询全部文件<br />get http://localhost:8080/api/admin/files?size=2&page=5 | HTTP 200，返回分页的所有记录                                 |
  | ADMIN-FILE-02 | USER 查询全部文件                                            | HTTP 403，无权查看文件管理列表                               |
  | ADMIN-FILE-03 | 不携带Token                                                  | HTTP 401，请提供有效的 Token，被TokenInterceptor 拦截        |
  | ADMIN-FILE-04 | 使用失效 Token                                               | HTTP 401，Token 无效或已失效，被TokenInterceptor 拦截        |
  | ADMIN-FILE-05 | 每页数量超过 100                                             | HTTP 400，分页参数不合法                                     |
  | ADMIN-FILE-06 | 检查响应字段                                                 | 不包含filePath，storedName；只返回AdminFileListItemDTO内的"id": 63,"userId": 211220iii685633,  "username": "tom","originalName": "hippopx.com.jpg","fileSize": 6903869,"contentType": "image/jpeg","createTime": "2026-11-04T23:29:03" |
  | ADMIN-FILE-07 | 普通用户查询自己的文件列表                                   | 只能看到自己的文件                                           |

- 状态：通过。


### A13：下载接口的访问控制与文件路径安全测试

- **代码文件：**
    - `FileController.java`
    - `FileService.java`
    - `FileStorageConfig.java`
    - 测试类：`FileControllerDownloadSecurityTest.java`

- **审计目标：**
  验证下载接口是否正确执行身份认证、文件所有权校验、物理路径边界校验，以及符号链接防护。

- **测试接口：**
  `GET /api/file/download/{fileId}`

- **复测方法及结果：**

  | 编号 | 测试场景 | 预期结果 | 实际结果 |
    |---|---|---|---|
  | DOWNLOAD-01 | 未携带有效 Token 下载文件 | HTTP 401 | 通过 |
  | DOWNLOAD-02 | 用户 A 下载用户 B 的文件 | HTTP 404 | 通过 |
  | DOWNLOAD-03 | 用户下载自己的文件 | HTTP 200，文件内容正确 | 通过 |
  | DOWNLOAD-04 | 数据库文件路径指向上传目录之外 | HTTP 404 | 通过 |
  | DOWNLOAD-05 | 数据库文件路径指向符号链接文件 | HTTP 404 | 通过 |

- **关键安全措施：**
    1. 下载前验证用户身份。
    2. 通过 `fileId` 和当前 `userId` 联合查询，限制文件所有权。
    3. 使用规范化路径和真实路径校验上传目录边界。
    4. 拒绝符号链接文件。
    5. 使用 `NOFOLLOW_LINKS` 打开文件，减少检查与实际读取之间的路径竞争风险。
    6. 使用已打开的文件句柄返回下载流，避免响应阶段再次按路径打开文件。

- **测试结果：**
  `FileControllerDownloadSecurityTest`：5 项测试全部通过，Failures=0、Errors=0、Skipped=0。

  `mvn clean test`：全量回归测试通过。

- **状态：通过本轮自动化安全测试。**

- **风险说明：**
  本轮测试验证了上述五种场景，不代表所有文件系统并发竞争风险均已消除。后续仍需结合文件删除接口的 TOCTOU 问题继续审计。
