cmake_minimum_required(VERSION 3.18)
project(pixup)

set(ncnn_DIR ${CMAKE_SOURCE_DIR}/ncnn-android-vulkan/${ANDROID_ABI}/lib/cmake/ncnn)
find_package(ncnn REQUIRED)

find_program(GLSLANGVALIDATOR_EXECUTABLE NAMES glslangValidator NO_CMAKE_FIND_ROOT_PATH)
if(NOT GLSLANGVALIDATOR_EXECUTABLE)
    message(FATAL_ERROR "glslangValidator not found")
endif()

set(SHADER_SPV_HEX_FILES)
macro(compile_shader SHADER_SRC)
    set(SHADER_SRC_FULLPATH ${CMAKE_CURRENT_SOURCE_DIR}/${SHADER_SRC})
    get_filename_component(SHADER_SRC_NAME_WE ${SHADER_SRC} NAME_WE)

    set(HEX_A ${CMAKE_CURRENT_BINARY_DIR}/${SHADER_SRC_NAME_WE}.spv.hex.h)
    add_custom_command(OUTPUT ${HEX_A}
        COMMAND ${GLSLANGVALIDATOR_EXECUTABLE} ARGS -V -s -x -o ${HEX_A} ${SHADER_SRC_FULLPATH}
        DEPENDS ${SHADER_SRC_FULLPATH} VERBATIM)

    set(HEX_B ${CMAKE_CURRENT_BINARY_DIR}/${SHADER_SRC_NAME_WE}_fp16s.spv.hex.h)
    add_custom_command(OUTPUT ${HEX_B}
        COMMAND ${GLSLANGVALIDATOR_EXECUTABLE} ARGS -DNCNN_fp16_storage=1 -V -s -x -o ${HEX_B} ${SHADER_SRC_FULLPATH}
        DEPENDS ${SHADER_SRC_FULLPATH} VERBATIM)

    set(HEX_C ${CMAKE_CURRENT_BINARY_DIR}/${SHADER_SRC_NAME_WE}_int8s.spv.hex.h)
    add_custom_command(OUTPUT ${HEX_C}
        COMMAND ${GLSLANGVALIDATOR_EXECUTABLE} ARGS -DNCNN_fp16_storage=1 -DNCNN_int8_storage=1 -V -s -x -o ${HEX_C} ${SHADER_SRC_FULLPATH}
        DEPENDS ${SHADER_SRC_FULLPATH} VERBATIM)

    list(APPEND SHADER_SPV_HEX_FILES ${HEX_A} ${HEX_B} ${HEX_C})
endmacro()

compile_shader(realesrgan_preproc.comp)
compile_shader(realesrgan_postproc.comp)
compile_shader(realesrgan_preproc_tta.comp)
compile_shader(realesrgan_postproc_tta.comp)
add_custom_target(generate-spirv DEPENDS ${SHADER_SPV_HEX_FILES})

add_library(pixup SHARED pixup_jni.cpp realesrgan.cpp)
add_dependencies(pixup generate-spirv)
target_include_directories(pixup PRIVATE ${CMAKE_CURRENT_BINARY_DIR})
target_link_libraries(pixup ncnn android jnigraphics log)
