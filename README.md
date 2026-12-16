# OIconDark

OIconDark 是一个面向 ColorOS 的无界面 LSPosed 模块, 用于补齐系统界面中的暗色图标背景.

## 功能

在系统暗色图标开启且使用默认矩形图标主题时, 模块会接管 ColorOS 的图标组装:

- 系统原生暗色主题资源 (如 `rec_night`) 直接放行
- 移除前景大面积纯色底板, 清理底板边缘 2px 混合像素, 保留连通的主体细节
- 不整图反色: 单色中性前景提亮到近白, 复杂前景暗部保守提亮, 彩色暗部保留色相和饱和度
- 背景替换为 `#383838 → #151515` 纵向渐变; 若背景由纯色底板和小图形组成, 会保留细节并叠到渐变上
- 非自适应单层图标仅在检测到可处理内容时转为前景, 否则保持原样
- 处理后的前景不再叠加 ColorOS 的额外灰度压暗滤镜, 背景继续使用系统压暗效果
- 不按包名做特判; 缓存版本变化时一次性清理旧图标缓存和桌面图标缓存

## 支持范围

- LSPosed 作用域: `com.android.launcher` (桌面), `com.android.settings` (设置), `com.coloros.smartsidebar` (智能侧边栏)
- 需要 ColorOS 的 `OplusUXIconLoaderImpl`、`UxIconPackageManagerExt` 和 `DefaultStyle` 接口
- Android 33 及以上

## 安装

1. 安装 APK
2. 在 LSPosed 管理器中启用 `OIconDark`
3. 作用域勾选桌面、设置和智能侧边栏
4. 相关进程自然重新创建后模块生效

## 故障排查

1. 确认 LSPosed 已启用 `OIconDark`
2. 确认作用域已勾选桌面、设置和智能侧边栏
3. 确认桌面暗色图标已开启, 图标主题为默认矩形主题
4. 查看日志: `adb logcat -s OIconDark:*`

## 项目

- 源码: https://github.com/lo0kie/OIconDark-lsposed
- LSPosed 模块仓库: https://github.com/Xposed-Modules-Repo/io.github.lo0kie.oicon
- 构建与发版: [docs/build-and-release.md](docs/build-and-release.md)

## 许可证

[MIT](LICENSE)
