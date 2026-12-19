# 第三方库

本目录是手动构建用的依赖，来源与许可证：

- `shizuku-api-13.1.5.jar`、`shizuku-provider-13.1.5.jar`、`shizuku-aidl-13.1.5.jar`、`shizuku-shared-13.1.5.jar`
  - 来源：Maven Central `dev.rikka.shizuku`，版本 13.1.5
    - https://repo1.maven.org/maven2/dev/rikka/shizuku/api/13.1.5/
    - https://repo1.maven.org/maven2/dev/rikka/shizuku/provider/13.1.5/
    - https://repo1.maven.org/maven2/dev/rikka/shizuku/aidl/13.1.5/
    - https://repo1.maven.org/maven2/dev/rikka/shizuku/shared/13.1.5/
  - 项目：https://github.com/RikkaApps/Shizuku-API
  - 许可证：MIT License
  - 每个 jar 是从对应 AAR 的 `classes.jar` 提取。
- `androidx-annotation-1.3.0.jar`
  - 来源：Google Maven `androidx.annotation:annotation:1.3.0`
  - 许可证：Apache License 2.0
  - 仅用于编译 Shizuku API 的注解引用，不打包进 APK。
- `ghostlock/arm64-v8a/libghostlock.so`、`ghostlock/LICENSE`、`ghostlock/NOTICE.md`
  - 来源：LSPosed/LSPrivilege（前身 YuKongA/ghostlock-app）`pre-release` 发布
    - https://github.com/LSPosed/LSPrivilege/releases/tag/pre-release
    - 同一份引擎文件也随 APK 打包为 `lib/arm64-v8a/libghostlock.so`；
      随 APK 的 GLK1 profile 是 `assets/ghostroot/profile.bin`。
  - 许可证：Apache License 2.0（全文见 `ghostlock/LICENSE`）
  - 这是预编译的 arm64 可执行 ELF（不是 JNI 库）；来源、commit、SHA-256 与
    profile 对应关系见 `ghostlock/NOTICE.md`。
