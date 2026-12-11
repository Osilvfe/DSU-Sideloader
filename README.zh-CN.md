# DSU Sideloader

[English](README.md) | **简体中文**

一个借 Android 的 DSU 功能方便安装 GSI 的小工具。
<div>
<img src="https://raw.githubusercontent.com/osilvfe/dsu-sideloader/master/other/preview_1.png" alt="预览" width="200"/>  
<img src="https://raw.githubusercontent.com/osilvfe/dsu-sideloader/master/other/preview_2.png" alt="预览" width="200"/>  
<img src="https://raw.githubusercontent.com/osilvfe/dsu-sideloader/master/other/preview_3.png" alt="预览" width="200"/>  
</div>

> **Fork 说明** —— 这是由 [Osilvfe](https://github.com/osilvfe) 维护的分支。原应用由 [VegaBobo](https://github.com/VegaBobo) 编写，原创功劳归于他。

## 功能

- Material 3 Expressive 界面，带预测式返回与共享轴转场
- 多 DSU 槽位：同时保留多份安装，并选择从哪一份启动（Android 12 及以上）
- 保数据更新：替换安装的分区镜像，同时保留其 `/data`，必要时可调整分区大小
- 在应用内直接移除、更新、重启到安装，无需走通知
- 操作模式从纯 ADB 一直到特权系统安装（见[操作模式](#操作模式)）

## 要求
- Android 10 或更高
- 已解锁 Bootloader
- 支持动态分区（Dynamic Partitions）的设备
- 一份你想用的 GSI！

社区 GSI：https://github.com/phhusson/treble_experimentations/wiki/Generic-System-Image-%28GSI%29-list

Google GSI：https://developer.android.com/topic/generic-system-image/releases

**记得使用与你的架构、VNDK 实现相匹配的 GSI。**

## 下载

最新 APK 见 [Releases](https://github.com/osilvfe/dsu-sideloader/releases/latest)。
想试用测试构建，可以在 [Actions](https://github.com/osilvfe/dsu-sideloader/actions) 页下载产物。

## 怎么用？
1. 安装应用
2. 首次打开时需要给某个文件夹读写权限：新建一个文件夹并授予访问  
   *这个文件夹用于存放临时文件，例如从压缩包中解出的 GSI*
3. 选择要安装的 GSI  
   *支持的格式：gz、xz、img 以及 zip（仅限 DSU 包）*
4. 可以按需调整安装参数  
   *例如修改动态系统的 userdata 大小*  
   *不建议修改 GSI 文件大小（让应用自动处理）*
5. 点“安装”
6. 等待完成！（可能需要一些时间）
7. 完成后，后续步骤视情况而定：
	- 已启用内置安装器：不需要额外操作。
	- 未启用内置安装器时，在 root / system / shizuku 操作模式下，会弹出系统的 DSU 界面让你确认安装，确认后查看通知，DSU 就会开始安装 GSI。
	- 在 ADB 操作模式下，应用会提示你执行一条 adb 命令；执行后会弹出系统的 DSU 界面让你确认，确认后 DSU 就会开始安装 GSI。
8. 动态系统就绪后，可以从通知里启动它，或者在操作模式支持的情况下，直接在应用内启动。
9. 存在安装时，安装卡片会提供**移除**、**更新**与**重启到 DSU**。更新只替换镜像、保留你的数据（见[槽位与更新](#槽位与更新)）。

更多用法见[操作模式](#操作模式)

## 槽位与更新

两者都需要**特权 root** 和内置安装器（见[操作模式](#操作模式)）。

### 槽位

设备可以同时保留多份 DSU 安装，常见的槽位名是 `alpha` 和 `dsu`。**DSU 槽位**卡片会列出已安装的槽位，点槽位标签决定下一次安装装到哪里，**新建槽位**会要求输入名字并为其创建一个安装目标。槽位需要 Android 12 或更高：更早的版本无法在默认槽位之外的槽位上发起安装。

### 更新

**更新**会把你选中的包里的镜像写入现有安装，并保留存放你数据的那一个镜像。其余镜像会按新镜像的大小重新分配，因此更新可能扩大或缩小分区，描述块范围的元数据也会随之重写。包里不再包含的分区会在之后被删除；userdata 镜像永远不会。

## 操作模式

DSU Sideloader 支持多种操作模式。它们决定了应用被允许做什么；模式是自动检测的，无法在应用内切换，它取决于你的 root 管理器与 Sui/Shizuku 管理器给了我们什么权限。应用会自动选择当前可用的、能力最强的模式（下面的列表按优先级排列，能提供越多功能的模式位置越靠前）。

部分功能需要**特权 root**：原生 root，或被 root shell 支撑的 Sui/Shizuku 授权。普通的 shell 授权足以安装，也足以通过 gsid 移除或重启安装，但不足以使用内置安装器、DSU 槽位和更新。

应用最终拿到哪些权限，由你的 root 管理器或 Sui/Shizuku 决定，而不是本应用：在那里授予 root，才会把 shell 模式变成 root 模式。

1. ADB：其他模式都不可用时的默认模式
- 只负责把选中的镜像准备好，交给系统的 DSU 应用去安装
- 需要执行 adb 命令来开始安装（该命令会调用系统的 DSU 应用安装已准备好的文件）
2. Shizuku：在授予 Shizuku 权限后获得
- 与 ADB 相同，但不需要执行任何 adb 命令
- 支持读取安装进度 ¹ ² ³
- 支持安装诊断（识别到常见错误时会给出有用信息）¹ ³
- 当 Sui/Shizuku 背后的授权是 root shell 时，应用会升级为 Root 模式。
3. Root：在用户授予 root 权限后获得
- Shizuku 模式的所有功能，且不需要任何特殊权限
- DynamicSystem API 相关功能（检查是否已安装 DSU、重启到 DSU、移除……全部在应用内完成）
- 支持内置 DSU 安装器 ⁴ ⁵
- 多 DSU 槽位，需要 Android 12 或更高
- 保数据地更新安装，保留其 userdata
4. System 模式：作为系统应用运行（安装我们的 Magisk 模块后获得）
- Shizuku 模式的所有功能
- 修复一些常见的 gsi/dsu 相关 SELinux 拒绝
- 自定义 gsid 二进制（可修复部分机型上的安装错误）⁵ ⁶
5. System/Root 模式：以系统应用身份并获得 root 权限运行（安装我们的 Magisk 模块并授予 root 后获得）
- root 与 system 操作模式的所有功能

¹ 需要 READ_LOGS 权限。
<br>
² 在 Android 10 与 11 上仅部分支持。
<br>
³ Android 13 需要“一次性日志访问权限”。
<br>
⁴ Android 10 不支持该功能。
<br>
⁵ 实验性功能，内置安装器代码在[这里](https://github.com/osilvfe/dsu-sideloader/blob/master/app/src/main/java/io/github/osilvfe/dsusideloader/installer/root/DSUInstaller.kt)。
<br>
⁶ 包含自定义 gsid 二进制的模块是可选的，对 AOSP gsid 二进制的改动可以在[这里](https://github.com/osilvfe/dsu-sideloader/tree/master/magisk-module/src/main/resources/aosp_patches)看到。

#### 建议

- 未 root 的设备：Shizuku 是相当不错的选择，无需折腾就能提供大部分功能，但你需要先安装并配置 [Shizuku](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api)。
- 已 root 的设备：对大多数人来说 Root 模式完全够用。
- 如果 DSU 功能出问题，试试 System/Root。
- 通过 Magisk root 的设备应使用 Magisk v24 或更高版本，更老的版本可能会破坏 DSU 功能。
- 强烈建议在官方（Stock）ROM 上使用本应用，部分第三方 ROM 也可能正常工作。

## 常见问题

1. DSU 安装顺利结束，但设备没有启动到所安装的 DSU，怎么办？
- 很可能是 AVB 阻止设备启动已安装的镜像，试试刷入禁用校验的 vbmeta，详情见[这里](https://developer.android.com/topic/generic-system-image#flash-gsi)。
2. 为什么不能把 userdata 设得很大？
- 你空闲空间越多，能用作 userdata 的也就越多；部分 Android 版本会限制可分配的上限（这个限制是 40%，并非本应用的限制，而是 Android 自身的设定。你可以使用我们的自定义 gsid 二进制，它把这个限制降到 20%；理论上可以彻底去掉，但不清楚是否会有副作用，所以决定只是调低）。
3. 为什么有“卸载 SD 卡”这个选项？
- 如果可用，DSU 会优先分配在 sdcard 上，但在某些情况下不支持在 sdcard 上分配（这取决于 SD 卡上的文件系统，以及系统本身是否允许），而在 SD 上分配又可能在某些设备上导致安装错误，所以提供这个选项来强制分配到设备内部存储。
4. 为什么内置安装器需要 root？
- 因为它使用了 Android 内部的 DynamicSystem API，需要 “MANAGE_DYNAMIC_SYSTEM”，这是签名级权限。绕开它的便利方式是使用 root：shell（2000）持有 “INSTALL_DYNAMIC_SYSTEM”，可以调用持有 “MANAGE_DYNAMIC_SYSTEM” 的 DSU 系统应用来安装镜像。
5. 更新怎么办？
- 本应用自带更新检查，可以在“关于”里检查更新。
6. 还有其他问题？
- 欢迎开 issue；排查问题时别忘了附上日志（在支持安装诊断的操作模式下，安装阶段可以直接在应用内取得日志）。

## 关于 DSU
DSU（Dynamic System Updates）是 Android 10 引入的功能，让开发者无需改动当前系统分区就能启动 GSI：它会新建分区来存放一个 GSI 与一份独立的 userdata，并在需要时从中启动。

遗憾的是，DSU 依赖动态分区（设备必须支持，否则无法使用），而且大多数 GSI 需要解锁 bootloader 才能正常启动（因为锁定 bootloader 时只允许启动 OEM 签名的 GSI）。

GSI 也可以在无 root 的情况下通过 DSU 安装：用 ADB 执行一些命令，安装流程详见 https://developer.android.com/topic/dsu

安装完成后，Android 会创建一条常驻通知，允许你启动到“动态系统”（通过 DSU 安装的 GSI），从而在不改动系统分区、也不破坏“真实 userdata”分区的情况下启动已安装的 GSI。

启动到动态系统后，你可以随意试用和测试；需要回到设备原本的系统镜像时，只要简单重启一次。

做长时间测试、可能需要反复重启时会比较痛苦，但可以启用“粘滞模式”，让它强制使用动态系统而不是设备原本的系统镜像；测试结束后关闭粘滞模式即可回到原系统镜像。

上面就是 DSU 的一个简单介绍：它是个很棒的功能，类似“双系统”方案，能力有限但非常安全（不会修改任何只读分区，即使 GSI 无法启动，简单重启一下就能回到设备原本的系统镜像）。

更多关于 DSU 的内容见：https://source.android.com/devices/tech/ota/dynamic-system-updates

## 如何启用粘滞模式？

重启到动态系统，然后：
- 在 adb 里执行：`adb shell gsi_tool enable`
- 或在设备的 adb shell 里执行：`gsi_tool enable`
- 或在设备内已 root 的 shell 里执行（例如已 root 的 GSI 上的 Termux）：`su -c 'gsi_tool enable'`

启用粘滞模式后，设备会始终启动到动态系统，而不是设备原本的系统镜像。

要关闭，用同一条命令，把 `enable` 换成 `disable`。

## 其他

应用图标由 [WSTxda](https://github.com/WSTxda) 绘制  
由 [Osilvfe](https://github.com/osilvfe) 维护，原应用由 [VegaBobo](https://github.com/VegaBobo) 编写

欢迎贡献翻译：在 `app/src/main/res/values-*/strings.xml` 中新增或修正某个语言，然后提交 Pull Request。
