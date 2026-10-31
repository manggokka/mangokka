# 동영상 저장 (VideoSaver)

인앱 브라우저로 페이지를 열면 `<video>` 태그와 네트워크 요청에서 동영상 파일을 감지하고, `Movies/VideoSaver/` 에 저장합니다.
Chrome 등에서 **공유 → 동영상 저장** 으로 주소를 넘겨도 됩니다.

한계: DRM 영상, blob: 스트림, HLS/DASH 는 저장 불가.
