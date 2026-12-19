#ifndef GVWFIRMWARE_UUID_H
#define GVWFIRMWARE_UUID_H

#include <format>
#include <random>
#include <string>

namespace gvw {
    inline std::string generateUuidV4() {
        std::random_device rd;
        std::mt19937_64 gen(rd());
        std::uniform_int_distribution<uint64_t> dis;

        uint64_t part1 = dis(gen);
        uint64_t part2 = dis(gen);

        part1 = (part1 & 0xFFFFFFFFFFFF0FFFULL) | 0x0000000000004000ULL;
        part2 = (part2 & 0x3FFFFFFFFFFFFFFFULL) | 0x8000000000000000ULL;

        return std::format("{:08x}-{:04x}-{:04x}-{:04x}-{:012x}",
                           static_cast<uint32_t>(part1 >> 32),
                           static_cast<uint16_t>(part1 >> 16),
                           static_cast<uint16_t>(part1),
                           static_cast<uint16_t>(part2 >> 48),
                           part2 & 0x0000FFFFFFFFFFFFULL);
    }
}

#endif //GVWFIRMWARE_UUID_H
