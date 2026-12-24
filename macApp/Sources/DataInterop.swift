import Foundation
import RelayShared

/// Copies between Kotlin byte arrays and Swift `Data`.
extension Data {
    init(_ bytes: KotlinByteArray) { self = DataInteropKt.dataOf(bytes: bytes) }
}

extension KotlinByteArray {
    static func of(_ data: Data) -> KotlinByteArray { DataInteropKt.bytesOf(data: data) }
}
