cmake_minimum_required(VERSION 3.22.1)
project("mcserverdroid")

# P0 最小原生模块：探测内核实际页大小（4KB / 16KB）并作为 16KB 对齐构建链路的验证载体。
# NDK r28+ 默认按 16KB 对齐编译；此处显式加链接参数做双保险。
add_library(page_probe SHARED page_probe.cpp)

find_library(log-lib log)
target_link_libraries(page_probe ${log-lib})

target_link_options(page_probe PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)
