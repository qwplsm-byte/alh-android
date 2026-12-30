# ALH 安卓版

图片超分（Real-ESRGAN）+ 视频补帧（RIFE v4.6），全本地处理，arm64。

- 图片：快速 2x / 快速 4x（animevideov3）、动漫 4x（x4plus-anime），存 Pictures/ALH
- 视频：帧率翻倍，分辨率压到 854 宽以内，保留音频，存 Movies/ALH

引擎：Tencent/ncnn、xinntao/Real-ESRGAN-ncnn-vulkan、nihui/rife-ncnn-vulkan（模型在 CI 构建时下载，不进仓库）。

GitHub Actions 自动编译，产物在 Actions 的 Artifacts 里。
