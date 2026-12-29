cmake_minimum_required(VERSION 3.22.1)
project(ab_adblock_client)
set(CMAKE_CXX_STANDARD 14)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_library(adblock-client SHARED
    adblockclient-lib.cpp
    third-party/ad-block/ad_block_client.cc
    third-party/ad-block/cosmetic_filter.cc
    third-party/ad-block/filter.cc
    third-party/ad-block/no_fingerprint_domain.cc
    third-party/ad-block/context_domain.cc
    third-party/ad-block/protocol.cc
    third-party/bloom-filter-cpp/BloomFilter.cpp
    third-party/hashset-cpp/hashFn.cc
    third-party/hashset-cpp/hash_set.cc
)
find_library(log-lib log)
target_link_libraries(adblock-client ${log-lib})
