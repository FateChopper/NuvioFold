# llama.cpp's build reads this after each `project()`, see `.cargo/config.toml`.
if(NOT PROJECT_NAME STREQUAL "llama.cpp")
    return()
endif()
if(APPLE)
    set(ask_processor "${CMAKE_OSX_ARCHITECTURES}")
endif()
if(NOT ask_processor)
    set(ask_processor "${CMAKE_SYSTEM_PROCESSOR}")
endif()
if(ask_processor MATCHES "x86_64|AMD64")
    # `supported()` looks for these before anything runs. Built for another system, they would be left out.
    foreach(part SSE42 AVX AVX2 FMA F16C BMI2)
        set(GGML_${part} ON CACHE BOOL "" FORCE)
    endforeach()
    # The graphics chips of Intel Macs are no faster, and give wrong answers.
    set(GGML_METAL OFF CACHE BOOL "" FORCE)
endif()
if(MINGW)
    add_compile_options("$<$<COMPILE_LANGUAGE:C>:-include${CMAKE_CURRENT_LIST_DIR}/mingw.h>")
    # Without "lib" in front of its name, the linker finds none of them.
    cmake_language(DEFER CALL set_target_properties ggml ggml-base ggml-cpu PROPERTIES PREFIX lib)
endif()
