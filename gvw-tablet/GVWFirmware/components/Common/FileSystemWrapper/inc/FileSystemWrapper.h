#ifndef GVWFIRMWARE_FILESYSTEMWRAPPER_H
#define GVWFIRMWARE_FILESYSTEMWRAPPER_H

#include <optional>
#include <string>

struct DirectoryCloser {
    void operator()(DIR* dir) const noexcept {
        if (dir) {
            ::closedir(dir);
        }
    }
};

class FileSystemWrapper {
public:
    static bool pathExists(const std::string& path);
    static bool isDirectory(const std::string& path);
    static bool containsInvalidPathComponents(const std::string& path);

    static std::optional<std::string> getDirectoryFromFilePath(std::string_view path);

    static void createFile(const std::string& filePath, mode_t mode = 0644);
    static void createDirectory(const std::string& path, mode_t mode = 0755);
    static void createDirectoryRecursive(const std::string& path, mode_t mode = 0755);

    static void removeFile(const std::string& path);
    static void removeDirectory(const std::string& path);
    static void removeDirectoryRecursive(const std::string& path);
};

#endif //GVWFIRMWARE_FILESYSTEMWRAPPER_H
