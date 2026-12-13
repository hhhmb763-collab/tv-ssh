# 电视 SSH（TV SSH）

为安卓电视（arm32 / Android 12）打造的 SSH 终端，手机局域网遥控，终端实时同步。

## 组成

- `tv/` 电视端（`com.tvssh.app`）：遥控器操作的主机列表、SSH 终端（密码/私钥登录、主机指纹确认、KeyStore 加密存凭据）、纯终端显示模式、全屏沉浸终端、MesloLGS NF 字体适配 zsh Powerlevel10k 图标；内嵌局域网服务，手机扫码即可用网页终端（仿 Termux，xterm.js）同步操作。
- `phone/` 手机端遥控（`com.tvssh.remote`）：启动自动发现局域网电视并自动连接已配对电视；自动连不上可扫码配对或手动 IP；内嵌与电视同步的 Termux 风格终端。

## 功能要点

- 电视与手机/电脑浏览器终端实时同步，支持 ANSI 颜色与 Powerlevel10k 渲染
- 手机网页/APP 可添加主机、点选连接、发命令、调字号（最小 6）
- 应用内更新：通过 GitHub 镜像站检测 Release 并下载安装
- 首次配对需电视遥控器确认，扫码链接可随时更换失效旧链接

## 构建

需要 JDK 21 与 Android SDK（platform 37.2、build-tools 37.0.0），手工构建脚本（无 Gradle）：

```bash
cd tv && JAVA_HOME=<jdk> ANDROID_SDK_ROOT=<sdk> KS_PASS=<你的签名密码> ./build.sh
cd phone && JAVA_HOME=<jdk> ANDROID_SDK_ROOT=<sdk> KS_PASS=<你的签名密码> ./build.sh
```

首次构建自动生成签名 keystore（不入库，请自行保管，覆盖更新需要同一签名）。

## 鸣谢与许可

- SSH：[JSch (mwiede fork)](https://github.com/mwiede/jsch)（BSD）
- 二维码：[ZXing](https://github.com/zxing/zxing)（Apache-2.0）
- 网页终端：[xterm.js](https://github.com/xtermjs/xterm.js)（MIT）
- 字体：MesloLGS NF（Powerlevel10k 推荐 Nerd Font）
