<h1 align="center">
  <img src="https://github.com/AdNotFound/EhViewer-Neko/raw/2a248efa398e0691e78d37f3c7cccb11bfefb740/app/src/main/ic_launcher_night-playstore.webp" width="150">
  <br>EhViewer-NekoInverter<br>
</h1>

<p align="center">
</p>
<div align="center">
  <h3>
    <a href="#描述">
    描述
    </a>
    <span> | </span>
    <a href="#更新">
    更新
    </a>
    <span> | </span>
    <a href="#下载">
    下载
    </a>
    <span> | </span>
    <a href="#截图">
    截图
    </a>
    <span> | </span>
    <a href="#常见问题">
    常见问题
    </a>
    <span> | </span>
    <a href="#开发">
    开发
    </a>
    <span> | </span>
    <a href="#感谢">
    感谢
    </a>
    <span> | </span>
    <a href="#许可证">
    许可证
    </a>
  </h3>
</div>

# 描述

NekoInverter 版的 EhViewer [白E]。原作者已不再维护，目前以兼容性修复与社区维护为主；不接受功能请求，欢迎提交 Pull Request。

# 更新

## 1.7.42.0

- 最低支持 Android 8.0，Android 6.0 / 7.x 请使用 legacy 分支
- 新增 My Tags 管理，支持标签着色、标签集编辑与批量操作
- 阅读器菜单重做，新增颜色滤镜、暖色调与单画廊布局设置
- 新增预测性返回手势，支持在高级设置中开关（Android 14 及以上）
- 数据库升级，继续阅读记录将重置，升级后无法降回旧版
- 修复各种 BUG

## 1.7.41.0

- 收藏夹新增快速搜索，支持阅读进度跳转
- 新增搜索语法限定词快捷条与补全提示
- 升级标签索引与搜索建议
- 内置 hosts 支持手动同步
- 支持 ECH
- 支持快速登录，登录后自动同步用户名与头像
- 条漫类画廊默认竖向滚动阅读
- 双页模式支持根据预览元数据预测跨页
- 阅读器侧边栏新增滚动指示器，支持手势拖拽与快速滚动
- 优化大屏与双栏布局体验
- 新增详情页到阅读器的滑动转场动画
- 新增调试 HUD 悬浮层与开发者模式开关
- 前台页面下载优先于预加载
- 完善 AMOLED 黑色主题
- 修复各种 BUG

# 下载

**注：最低支持 Android 8.0（API 26），建议使用 Android 9 及以上版本系统**

如无单独发布页，可前往 [Github Actions](https://github.com/AdNotFound/EhViewer/actions) 下载最近一次成功构建的 CI 版本。

Android 6.0 / 7.x 设备请使用 `legacy` 分支：前往 [legacy 分支的 Actions 记录](https://github.com/AdNotFound/EhViewer/actions?query=branch%3Alegacy) 下载

# 截图

<img src="https://github.com/AdNotFound/EhViewer-Neko/blob/test/app/pic/Screenshot_EHV.jpg?raw=true" width="200" />


# 常见问题

**挂梯子后打不开**

- 尝试关闭 设置-高级 中的 “内置 hosts.txt” 和 “域名前置”

**首次登录进不去里站**

- 确保你的账号有里站权限，且**在登录时必须使用干净的欧美 IP**，登录成功后可换用其他 IP 不受影响
- 也可以使用 Cookie 登录

**其它任何白屏、509、Sad Panda 问题**

- 换 IP，换到能用为止


**我订阅了标签，但是订阅页面提示我没有订阅**

- 打开任意一个画廊后再返回访问订阅页面

**其他问题**

- 善用搜索引擎，或者去 E-Hentai 论坛提问

# 开发

建议使用完整的 Android 开发环境，配置 Android SDK 与 JDK 21。

常用命令：

- `./gradlew assembleDebug`：构建调试 APK
- `./gradlew lintDebug`：运行 Android Lint
- `./gradlew ktlintCheck`：检查 Kotlin 与 Gradle Kotlin DSL 风格
- `./gradlew testDebugUnitTest`：运行 JVM 单元测试

# 感谢

本项目受到了诸多开源项目的帮助

- [AOSP & AndroidX](https://source.android.com/)
- [Kotlin & KotlinX](https://kotlinlang.org/)
- [Coil](https://coil-kt.github.io/coil/)
- [FullDraggableDrawer](https://github.com/PureWriter/FullDraggableDrawer)
- [jsoup](https://jsoup.org/)
- [libarchive](http://www.libarchive.org/)
- [Material Components for Android](https://github.com/material-components/material-components-android)
- [Nettle](https://www.lysator.liu.se/~nisse/nettle/)
- [OkHttp](https://square.github.io/okhttp/)
- [RikkaX](https://github.com/RikkaApps/RikkaX)
- [Ktor](https://ktor.io/)
- [XZ Utils](https://tukaani.org/xz/)

标签翻译数据

- [EhTagTranslation](https://github.com/EhTagTranslation/Database)

# 许可证

本仓库原协议为 APL2.0，于 [#8cd551e](https://github.com/EhViewer-NekoInverter/EhViewer/commit/8cd551ecb8444abdd9642f30002c8a8fe7eec103) 变更为 GPL3.0

    Copyright 2014-2019 Hippo Seven
    Copyright 2020-2026 AdNotFound, Moedog, NekoInverter, Tarsin Norbin, and other contributors

    EhViewer is free software:
    you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation,
    either version 3 of the License, or (at your option) any later version.

    EhViewer is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
    without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
