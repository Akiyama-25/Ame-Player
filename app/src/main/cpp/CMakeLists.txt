cmake_minimum_required(VERSION 3.22.1)
project("decent_usb_audio" C CXX)

set(CMAKE_CXX_STANDARD 17)

add_library(decent_usb_audio SHARED
    usb-audio-output.cpp
    parametric-eq.cpp
    parametric-eq-jni.cpp
)

find_library(log-lib log)
target_link_libraries(decent_usb_audio
    ${log-lib}
)

target_compile_options(decent_usb_audio PRIVATE
    $<$<CONFIG:Release>:-O3>
)
