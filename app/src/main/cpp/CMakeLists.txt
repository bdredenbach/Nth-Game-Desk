cmake_minimum_required(VERSION 3.22.1)

add_link_options("-Wl,-z,max-page-size=16384")

add_subdirectory(winlator)
add_subdirectory(vortekrenderer)
add_subdirectory(virglrenderer)
add_subdirectory(midihandler)
add_subdirectory(gladiorenderer)