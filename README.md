# Limbus Localizer · 边狱公司安卓汉化启动器

[![Release](https://img.shields.io/github/v/release/sorawithcat/Limbus-Company-Localization-Sandbox?color=crimson)](https://github.com/sorawithcat/Limbus-Company-Localization-Sandbox/releases)
[![最低 Android 8](https://img.shields.io/badge/Android-8%2B-brightgreen.svg)](#安装)
[![License](https://img.shields.io/badge/License-GPL--3.0-lightgrey.svg)](LICENSE)

用中文玩安卓版《边狱公司》。不用 Root，也不用改游戏安装包。支持 Google 和 Apple 登录。

## 安装

从 [下载页](https://github.com/sorawithcat/Limbus-Company-Localization-Sandbox/releases/latest) 下载 `LimbusLocalizer-v1.2.6-arm64-v8a.apk`，大小为 **133,420,121 字节**（约 127.2 MiB）。需要 Android 8 或更高版本的 arm64 手机，建议留出 15～20 GB 空间。

**从原项目换过来？** 两个版本的签名不同，不能直接覆盖。先确认账号已绑定，在旧启动器的「工具」里导出资源，再卸载旧启动器。换好后可以导入资源。不要卸载正版游戏。

1. 第一次打开，按手机提示授权。切出去登录时游戏容易被关掉的话，可以允许后台运行。
2. 点 **一键安装**，启动器会同步游戏，装好汉化和字体。手机上没有正版游戏时，会打开 Google Play。装好后直接回启动器，不用打开正版游戏再下一份资源。
3. 点 **启动游戏**。第一次进游戏要登录、下载资源。资源下好后，启动器会准备汉化。回到首页，点 **重启并应用更改**。如果游戏已经退出，直接点 **启动游戏**。

以后打开只要点 **启动游戏**。如果游戏还在运行，点 **返回游戏** 就能接着玩。

**两边都下过资源？** 先确认账号已绑定，能从启动器登录同一账号。在「工具 → 清理正版游戏资源」点「打开正版游戏」，在正版登录页点「Clear All Caches」（清除全部缓存）。清完直接退出，别重新下载。以后从启动器进游戏，保留正版游戏用来更新。

### 安装不上怎么办？

- **提示解析错误或缺少开发者证书**　先对照下载页的文件名和字节数，别下成源码压缩包。用手机浏览器从上面的链接重新下载 APK，下载完成后从文件管理器打开。仍然报错的话，请保留完整提示截图，不用关闭系统安全检查。
- **提示与已安装的应用冲突**　先确认旧版来自哪个项目。本仓库的正式版可以直接覆盖。其他版本请先按上面的说明绑定账号、备份资源，别直接卸载。
- **提示不允许安装**　确认下载来源后，按系统提示给打开 APK 的浏览器或文件管理器授予安装权限。
- **提示设备不兼容**　确认系统支持 Android 8 及以上和 ARM64。反馈时请附上手机型号、系统版本、文件大小和报错截图。

## 自动更新

- **游戏**　在 Google Play 更新正版游戏后，启动器会自动同步。
- **汉化**　默认用零协会。打开启动器会提前查版本，启动时只更新你选的汉化。网慢可以点「跳过更新」，连不上时继续用已装好的汉化。自己导入的包不会自动换成在线版。
- **启动器**　打开时会从[这个仓库](https://github.com/sorawithcat/Limbus-Company-Localization-Sandbox/releases/latest)检查并下载新版。下载完，在右上角「设置」点「安装新版」，按系统提示确认。以后更新这个版本直接覆盖安装，别先卸载。

在线更新只留最新一份。下载汉化、字体和启动器时能看速度，知道文件大小时还会估算剩余时间。更新启动器后第一次打开会显示本次改动。

游戏里下载了新资源，启动器会等下载稳定后重新应用汉化。看到「重启并应用更改」时，打完这局再重启就行。

## 换汉化包

在「汉化」点「换个来源」，选好就会自动查找并安装最新版。只想用零协会，选「零协会汉化」。想加上 MEOWPHISTO 的翻译，选「零协会 + MEOWPHISTO 补丁」。也可以添加公开的 GitHub 仓库。

新来源装好后才会切换。点「检查更新」可以随时更新当前来源。游戏还开着的话，点「重启并应用更改」。

已有 ZIP、7Z 或解压后的文件夹，在「汉化 → 高级设置 → 本地汉化包」里选就行。也可以把包放进 `Download/LimbusLocalizer`，点「授权并安装」。只有扫描下载目录才需要允许访问所有文件，在线安装和直接选文件都不用。

## 换游戏字体

在「汉化 → 游戏字体」点「试试自己的文字」，输入一句话，再点「换字体」对比已下载的字体。游戏还开着的话，点「重启并应用更改」。

默认跟随汉化包。没带字体时用更纱黑体。更纱黑体的粗体和常规版都能离线用，思源黑体和霞鹜文楷首次选用时下载。也可以导入自己的 TTF 或 OTF 文件，新导入的会替换上一次导入的字体。

手动选过字体后，换汉化包和更新都不会改掉它。

## 常见问题

- **想用原文玩，还得再下一遍吗？**　在「汉化」里关掉「使用汉化」，从启动器重启游戏就行。直接打开正版会用另一份资源。
- **刷完初始，点绑定或请求继承码没反应**　先在游戏里看账号有没有绑定。还在用游客号时，别卸载启动器或清除数据，导出资源也保不住游客号。反馈时说一下点了哪个按钮、有没有弹窗和大概时间，别发继承码。
- **汉化不显示**　在「工具」点「修复汉化」。会先用已安装的包重建汉化，在线包损坏时会尝试重新下载。本地包缺文件时需要重新导入。
- **手机空间不够**　在「工具」查看游戏资源、汉化包、字体和临时文件各占多少空间。「清理临时文件」只清理启动器下载的汉化压缩包和临时文件，保留已装的汉化、游戏资源和自己导入的原文件。
- **切回游戏时要重新加载**　到「设置」允许后台运行，再到系统设置里允许自启动。
- **战斗时闪退**　回到启动器看看首页提示。如果提示内存不足，先关掉几个后台应用。画面兼容模式可以在「设置」里手动开启，重启游戏后生效。如果还会闪退，请在「工具」里导出日志，反馈时附上闪退时间和当时在打的关卡。
- **换手机不想重下资源**　在旧手机打开「工具」，点「导出资源」。把 ZIP 传到新手机，再点「导入资源」。导出和导入时会关闭游戏。

<details>
<summary>旧版界面截图</summary>

<p align="center">
  <img src="assets/screenshots/01-launch.jpg" width="30%" alt="01 启动台">
  &nbsp;
  <img src="assets/screenshots/02-localize.jpg" width="30%" alt="02 语言覆写">
  &nbsp;
  <img src="assets/screenshots/03-maintenance.jpg" width="30%" alt="03 维护终端">
</p>

</details>

## 致谢

本项目从 [KONGT1AO 的启动器](https://github.com/KONGT1AO/Limbus-Company-Localization-Sandbox) 分支而来，基于 [BBBEANNN/limbusZhCN](https://github.com/BBBEANNN/limbusZhCN)（GPL-3.0）开发。感谢以下开源项目。

- [**ServenScorpion/VirtualApp**](https://github.com/ServenScorpion/VirtualApp) 提供免 Root 的游戏运行环境。
- [**microG GmsCore**](https://github.com/microg/GmsCore) 提供 Google 登录支持。
- [**Sarasa Gothic（更纱黑体）**](https://github.com/be5invis/Sarasa-Gothic) 提供内置中文字体（SIL OFL 1.1）。

更多许可证及组件声明详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## 声明

本项目由玩家开发，未获得 Project Moon 官方授权，与官方没有隶属或合作关系。游戏和相关美术、音乐、文本的权利归 Project Moon 所有。汉化文本版权归各翻译团队所有。

本仓库只提供启动器，不分发汉化包和正版游戏安装包。请勿把使用汉化工具的游戏截图发给官方客服或官方社区。使用第三方沙箱工具有风险，请自行承担。
