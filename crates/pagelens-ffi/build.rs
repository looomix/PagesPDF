//! 让 Linux 上构建出的 `libpagelens_ffi.so` 能从自身所在目录加载 ONNX Runtime 等随构建产出的动态库。
//! `ort` crate 的 `copy-dylibs` 会把 `libonnxruntime.so.*` 复制到产物目录，这里补上 `$ORIGIN` rpath，
//! JVM / 其他宿主通过绝对路径加载 `.so` 时即可找到依赖库。

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    let target_os = std::env::var("CARGO_CFG_TARGET_OS").unwrap_or_default();
    if target_os == "linux" {
        println!("cargo:rustc-link-arg=-Wl,-rpath,$ORIGIN");
    }
}
