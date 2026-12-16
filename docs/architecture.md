# 架构

## 模块

- `app`: LSPosed 模块入口, 负责加载目标进程并安装 Hook.
- `hooks`: 通用的 ColorOS 图标管线 Hook、作用域能力路由和安装器; `hooks.launcher` 子包只保留 Launcher 专属缓存处理.
- `contract`: 目标包名、日志标签等共享合同, 同时从 `locals/strings.json` 生成模块文案资源.

## 目标进程

模块使用静态作用域, 进入 `com.android.launcher`、`com.android.settings` 和 `com.coloros.smartsidebar`. ColorOS 图标由调用方进程各自装配, 因此模块按包注入这些进程, 不再按进程名筛选. 不申请界面相关的包可见性, 也不包含 Activity.

三个目标包共用图标构造 Hook 和框架主题图标缓存绕过. 只有 `com.android.launcher` 额外安装 Launcher 数据库和图标缓存清理.

## Hook 流程

1. 仅 Launcher: `LauncherAppState#getIconCache()` 首次返回时检查缓存版本, 版本不一致就调用 `BaseIconCache#clearIconsCacheAndDb()` 清理旧图标数据库和内存缓存, 并将 `launcher.db` 中 `itemType = 0` 的桌面工作区图标 BLOB 置空, 让 Launcher 从重建后的图标缓存重新取图.
2. 三处共用: `UxIconPackageManagerExt#getCachedIconForThemeHelper()` 对每个 `(pkg, resId)` 绕过一次旧主题缓存, 让图标重新经过组装管线; 已是 OIconDark 结果的缓存直接命中.
3. `DefaultStyle#tryLoadThemeIcon()` 执行期间通过线程局部标记保护系统主题资源路径, 包括 `rec_night` 等 ColorOS 原生暗色前景. 该路径下的图标组装直接放行, 不修改前景也不替换背景.
4. 主题资源不存在、回退到应用原始图标时, `OplusUXIconLoaderImpl#buildAdaptiveIconDrawable()` 和 `buildAdaptiveIconDrawableForThirdParty()` 在系统暗色图标模式且使用默认矩形主题时接管背景.
5. 前景先克隆并渲染成 64px 分析图和 192px 输出图. 只在满足以下条件时识别为纯色底板: 浅色中性或高饱和纯色、面积大、宽高覆盖足够、居中、内部亮度方差低、覆盖整图边缘或四边中段覆盖率足够, 且移除后仍有可见主体. 内缩圆角底板和整块贴边底板都走同一规则.
6. 移除底板后, 只清理底板边缘 2px 内的抗锯齿混合像素; 与底板不连通的内部白色细节保留. 暗前景不做整图反色: 单色中性前景提高到浅色, 复杂前景的中性暗部做保守提亮, 深色彩色按 HSV 明度提亮并保留色相和饱和度.
7. 没有识别出底板时, 已具备深色背景的整图保持原样; 透明前景只有在覆盖面积不大且暗部占比明显时才提亮.
8. 自适应背景层如果由大面积纯色底色和小型图形细节组成, 会移除纯色底, 把剩余细节输出为透明 `BitmapDrawable`, 再与独立的 `#383838 → #151515` 纵向渐变层组合为 `LayerDrawable`; 不把渐变预先烘焙进位图, 让原系统方法对两层应用一致的缩放和暗色滤镜. 纯色背景或复杂背景仍直接使用暗色渐变. 处理后的前景以 `ProcessedIconDrawable` 返回.
9. 非自适应图标仅在识别出可处理底板或暗前景时转为前景, 否则保持原样.
10. 处理后的前景包装为 `ProcessedIconDrawable`, 只忽略 ColorOS 的灰度 `LightingColorFilter`, 避免二次压暗, 其他颜色滤镜保留; 背景合成结果仍由原方法处理, 暗色渐变会再经过系统的暗色滤镜.
11. 模块不再在最终扁平 Bitmap 或主题转换结果上删像素, 避免把成品图标清成透明.

步骤 2 至 11 由所有目标进程共用, 不包含针对设置或智能侧边栏的包级处理分支. 模块不修改系统暗色图标总开关; 只有系统本身处于暗色图标模式时才接管背景.

## 性能

- 64px 分析工作区按线程复用; 192px 输出工作区按图标复用, 前景与背景共享同一组数组.
- 像素统计在一次扫描内完成; 亮度方差和边框覆盖率只在通过基本几何条件的候选组件上计算.
- 提亮使用预计算查找表; 连通域标签数组在去除底板阶段复用于边缘距离计算, 避免额外数组分配.

## 日志与错误处理

- 所有模块日志通过 `ModuleLog` 输出, 统一 TAG 为 `OIconDark`.
- Release 包通过 R8 移除 `Log.d` 和 `Log.v`, 保留 `Log.i`, `Log.w`, `Log.e`.
- 同一阶段的重复异常通过 `warnOnce` / `errorOnce` 去重, 避免批量加载图标时刷屏.
- Hook 安装失败只禁用对应能力; 图标处理失败回退原图或深色渐变, 不让目标进程崩溃; 模块日志不记录被处理应用包名.
