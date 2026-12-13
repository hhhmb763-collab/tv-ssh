# 电视 SSH（TV SSH）v1.2.0

为电视 / 安卓盒子遥控器操作设计的 SSH 连接工具。
目标设备：**arm32（armeabi-v7a）+ Android 12**，同时兼容 arm64 / x86、Android 8.0+。

- 包名：`com.tvssh.app`
- minSdk 26（Android 8.0）/ targetSdk 31（Android 12）
- 纯 Java、**无 native 库**，所以 arm32 能装，不挑 CPU 架构
- APK 约 1.9 MB（含 Nerd Font 字体与网页终端）
- 界面：**Google Material Design 3（MD3）深色规范**——官方 baseline dark
  配色（primary `#D0BCFF` / surface `#141218` 等）、MD3 形状
  （按钮全圆角、卡片 16dp、输入框 4dp）、Filled / Filled Tonal /
  Outlined 按钮、Assist Chip、Outlined Text Field。
  为保持 arm32 小体积与流畅度，MD3 组件用原生 View 按规范实现，
  未引入 Material Components 大库。
- SSH 协议：开源 [JSch](https://github.com/mwiede/jsch)（mwiede 维护版
  2.28.9，BSD 许可，见 `LICENSE-JSch.txt`），其余代码为本项目自研。
- 二维码：开源 [ZXing](https://github.com/zxing/zxing) core 3.5.3（Apache 2.0）。
- 网页终端：开源 [xterm.js](https://github.com/xtermjs/xterm.js) 5.5.0（MIT）。
- 终端字体：内置 MesloLGS NF（Powerlevel10k 官方推荐 Nerd Font），
  电视终端与手机网页共用，zsh p10k 图标正常显示。

## 功能

### v1.2.0：网页按 ZeroTermux 截图重做 + 电视终端不显示修复

- 网页改为与 Termux/ZeroTermux 截图一致的全屏纯黑终端：无标题栏、无卡片，
  底部两行额外按键栏（ESC ⇹ CTRL ALT — ↑ ⏎ / INS END SHIFT : ← ↓ →），
  faint 水印手势提示；双击命令窗口打开快捷栏、双击最左打开会话栏、
  双击最右或双指单击打开工具箱、边缘滑动同样可打开。
- 网页适配手机与电脑：手机全屏 + 按键栏贴键盘上方，电脑全屏终端 +
  侧滑会话栏/工具箱，字号与按键栏可调。
- 电视终端输入后不显示的修复：命令发送改用回车 `\r`（zsh vi 模式下
  `\n` 可能不执行）、终端布局权重写死、ANSI 解析补全 DCS/APC/字符集与
  清屏同步、字体空兜底；状态行新增诊断（收到 KB / 已发送条数），
  连接后无输出会给出提示，读取错误直接显示在终端里。

### v1.3.0 新增：手机扫码遥控（解决电视打字母不方便）

- 电视主界面 / 终端页点「手机扫码」，电视显示二维码；
  手机和电视连同一局域网，扫码打开网页（无需装 App，链接带令牌）。
- 手机网页是 **Termux 风格终端**（xterm.js）：黑底、额外按键栏
  （ESC / TAB / CTRL / ALT / 方向键 / HOME / END / PGUP / PGDN），
  点终端可直接打字，SSE 实时推送原始终端流，**与电视同步显示**。
- **适配 zsh Powerlevel10k**：网页完整渲染 ANSI 颜色与 p10k 提示符，
  MesloLGS NF 字体由电视端下发给网页，图标不缺字；终端尺寸会同步给
  服务器 PTY，提示符按手机宽度排版。vim / top 等全屏程序在网页也能用。
- 手机上还能添加主机、点主机让电视连接，电视全程不用打字母。
- 显示设置（主界面 / 终端页「设置」）：终端字号默认 22sp 调大，
  底部输入/命令区默认 85% 调小，均可滑杆自定义（遥控器左右键调节），
  快捷键行 / 常用命令行可隐藏，实时生效并保存。


- 主机列表：大卡片，遥控器方向键移动（MD3 紫色焦点描边），OK 连接
- 新增 / 编辑 / 删除主机：名称、IP/域名、端口、用户名
- 登录方式：密码、OpenSSH 私钥（可带口令）、连接时再输密码
- 连接后自动执行命令（如 `cd /srv && ls -la`）
- 终端页（命令型终端，专为遥控器设计）：
  - 上方看输出，下方一行输入命令发送（电视键盘 / USB·蓝牙键盘均可，Enter 发送）
  - 快捷键 Chip：Ctrl+C / Ctrl+D / Ctrl+Z / Tab 补全 / Esc / 方向键 / 翻页
  - 常用命令 Chip：`ls -la`、`pwd`、`cd ..`、`df -h`、`free -m`、`ip a`、`whoami`、`exit`
  - 历史命令上条/下条、字号 A-/A+、清屏、断开/重连
  - 「隐藏」输入模式：sudo 输密码时屏幕不显示
  - ANSI 颜色/控制序列自动清理，退格与进度条回车覆写正常处理
- 安全：
  - 密码 / 私钥 / 私钥口令用 AndroidKeyStore 的 AES-GCM 加密保存，不备份、不上传
  - 主机指纹 TOFU：首次连接弹窗确认指纹，之后自动核对，变化时警告拦截
  - 服务器保活（30 秒心跳），电视息屏不掉线（连接页保持亮屏）

## 已知限制

- 电视端是命令型终端，适合执行命令看输出，ANSI 颜色会被清理（图标字体正常）；
  `vim`、`top` 等全屏程序在电视上显示不完整，用 Ctrl+C 退出。
  需要完整颜色 / 全屏终端时，用手机扫码网页（xterm.js 完整渲染）。
- 私钥粘贴进电视比较麻烦，建议先在电脑上把私钥内容通过
  「电视文件传输」类应用或 ADB 输入法粘贴，或直接用密码登录。

## 安装到电视

任选一种：

1. **U 盘**：把 `TVSSH_v1.2.0_arm32-Android12.apk` 拷到 U 盘，插电视用文件管理器打开安装
   （需在电视设置里允许「未知来源」安装）。
2. **ADB**（电视开启开发者选项 / 网络调试后）：
   ```bash
   adb connect <电视IP>:5555
   adb install -r TVSSH_v1.2.0_arm32-Android12.apk
   ```
3. 电视自带的应用安装器 / 文件传输应用推送安装。

装好后在应用列表（或 Leanback 桌面）打开「电视 SSH」，
点「＋ 新增主机」填服务器信息，保存后 OK 键连接。

## 遥控器操作速查

| 按键 | 作用 |
|---|---|
| 方向键 | 移动焦点（紫色描边为当前项） |
| OK | 打开 / 连接 / 在输入框上弹出电视键盘 |
| 返回 | 上一页（终端里先确认断开） |

接 USB / 蓝牙键盘打字更快，Enter 直接发送命令。

## 从源码构建

不需要 Gradle，手工工具链构建（JDK 17+、Android SDK build-tools）：

```bash
export JAVA_HOME=<JDK路径>
export ANDROID_HOME=<Android SDK路径>
./build.sh
# 产物：dist/TVSSH_v1.2.0_arm32-Android12.apk
```

`build.sh` 依次执行 aapt2 编译资源 → javac（Java 8 字节码）→
d8 转 dex（min-api 26）→ zipalign → apksigner 签名。
首次构建自动生成 `tvssh-release.keystore` 自签名密钥，
**更新安装必须用同一签名**，请妥善保管该文件（源码包不含 keystore）。

## 目录结构

```
app/src/main/AndroidManifest.xml      清单（Leanback 入口、横屏）
app/src/main/java/com/tvssh/app/
  MainActivity.java                   主机列表
  EditHostActivity.java               新增/编辑主机
  TerminalActivity.java               SSH 终端（JSch 集成、指纹确认、快捷键）
  HostStore.java                      配置存储 + KeyStore 加密
  Ui.java                             MD3 配色与组件、终端字体
  LanRemote.java                      局域网 HTTP/SSE 服务、二维码、令牌鉴权
  Settings.java                       显示设置（字号/底部大小/显隐）
app/src/main/assets/
  remote.html                         手机网页（Termux 风格 xterm.js 终端）
  xterm.js / xterm.css / addon-fit.js 开源 xterm.js
  fonts/MesloLGS-NF-Regular.ttf       Powerlevel10k 推荐 Nerd Font
libs/jsch.jar                         开源 JSch 2.28.9
libs/zxing-core.jar                   开源 ZXing 二维码
build.sh                              构建脚本
```
