import Photos

enum PhotoSaver {
    /// 存进系统相册。同时有 HEIC 和 RAW 时，合成同一张照片。
    static func save(_ photo: CapturedPhoto) async throws {
        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else {
            throw CameraError.photoLibraryDenied
        }

        try await PHPhotoLibrary.shared().performChanges {
            let request = PHAssetCreationRequest.forAsset()
            if let processed = photo.processed {
                request.addResource(with: .photo, data: processed, options: nil)
                if let raw = photo.raw {
                    request.addResource(with: .alternatePhoto, data: raw, options: nil)
                }
            } else if let raw = photo.raw {
                request.addResource(with: .photo, data: raw, options: nil)
            }
        }
    }
}
