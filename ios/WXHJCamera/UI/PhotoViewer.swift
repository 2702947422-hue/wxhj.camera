import SwiftUI

/// 全屏查看刚拍的照片，可以双指或双击放大。
struct PhotoViewer: View {
    let image: UIImage
    let onClose: () -> Void

    var body: some View {
        ZStack(alignment: .topLeading) {
            Color.black.ignoresSafeArea()
            ZoomableImage(image: image)
                .ignoresSafeArea()
                .accessibilityLabel("刚拍的照片")
            Button(action: onClose) {
                Image(systemName: "xmark")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(Color.white)
                    .frame(width: 44, height: 44)
                    .background(Color.black.opacity(0.5), in: Circle())
            }
            .accessibilityLabel("返回拍照")
            .padding(12)
        }
        .statusBarHidden()
    }
}

enum PhotoPreview {
    /// 查看用的图片长边最多 3000 像素，放大够清楚，也不会占太多内存。原图已经在相册里。
    static func size(for original: CGSize, longestSide: CGFloat = 3000) -> CGSize {
        let longest = max(original.width, original.height)
        guard longest > longestSide else { return original }
        let ratio = longestSide / longest
        return CGSize(width: (original.width * ratio).rounded(), height: (original.height * ratio).rounded())
    }
}

private struct ZoomableImage: UIViewRepresentable {
    let image: UIImage

    func makeUIView(context: Context) -> ZoomView { ZoomView(image: image) }

    func updateUIView(_ uiView: ZoomView, context: Context) {}
}

private final class ZoomView: UIScrollView, UIScrollViewDelegate {
    private let imageView: UIImageView
    private var laidOutSize = CGSize.zero

    init(image: UIImage) {
        imageView = UIImageView(image: image)
        super.init(frame: .zero)
        imageView.contentMode = .scaleAspectFit
        addSubview(imageView)
        delegate = self
        maximumZoomScale = 6
        showsHorizontalScrollIndicator = false
        showsVerticalScrollIndicator = false
        contentInsetAdjustmentBehavior = .never

        let doubleTap = UITapGestureRecognizer(target: self, action: #selector(toggleZoom(_:)))
        doubleTap.numberOfTapsRequired = 2
        addGestureRecognizer(doubleTap)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("只在代码里创建")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        // 放大时也会走到这里，只有视图大小真的变了才重新排版。
        guard bounds.size != laidOutSize else { return }
        laidOutSize = bounds.size
        zoomScale = 1
        imageView.frame = CGRect(origin: .zero, size: bounds.size)
        contentSize = bounds.size
    }

    func viewForZooming(in scrollView: UIScrollView) -> UIView? { imageView }

    @objc private func toggleZoom(_ gesture: UITapGestureRecognizer) {
        if zoomScale > 1 {
            setZoomScale(1, animated: true)
            return
        }
        let center = gesture.location(in: imageView)
        let size = CGSize(width: bounds.width / 3, height: bounds.height / 3)
        let origin = CGPoint(x: center.x - size.width / 2, y: center.y - size.height / 2)
        zoom(to: CGRect(origin: origin, size: size), animated: true)
    }
}
