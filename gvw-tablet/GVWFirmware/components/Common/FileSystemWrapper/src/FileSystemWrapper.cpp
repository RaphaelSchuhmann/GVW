#include "../inc/FileSystemWrapper.h"

#include <fcntl.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>
#include <cerrno>
#include <cstring>
#include <dirent.h>
#include <memory>

#include "FileSystemWrapperException.h"

bool FileSystemWrapper::pathExists(const std::string& path) {
    struct stat status{};
    return lstat(path.c_str(), &status) == 0;
}

bool FileSystemWrapper::isDirectory(const std::string& path) {
    struct stat status{};

    return lstat(path.c_str(), &status) == 0 && S_ISDIR(status.st_mode);
}

bool FileSystemWrapper::containsInvalidPathComponents(const std::string& path) {
    std::size_t pos = 0;

    while (pos < path.size()) {
        const std::size_t nextSlash = path.find('/', pos);
        const std::size_t end = nextSlash == std::string::npos ? path.size() : nextSlash;

        if (const std::string_view component{path.data() + pos, end - pos}; component == "." || component == "..") {
            return true;
        }

        if (nextSlash == std::string::npos) {
            break;
        }

        pos = nextSlash + 1;
    }

    return false;
}

std::optional<std::string> FileSystemWrapper::getDirectoryFromFilePath(const std::string_view path) {
    if (path.empty() || path.find('\0') != std::string_view::npos || path.front() != '/' || path.back() == '/') {
        return std::nullopt;
    }

    const std::size_t lastSlash = path.find_last_of('/');
    if (lastSlash == 0) {
        return "/";
    }

    const size_t dirEnd = path.find_last_not_of('/', lastSlash);
    if (dirEnd == std::string::npos) {
        return "/";
    }

    return std::string(path.substr(0, dirEnd + 1));
}

void FileSystemWrapper::createFile(const std::string& filePath, const mode_t mode) {
    const auto parentDirectory{getDirectoryFromFilePath(filePath)};

    if (!parentDirectory.has_value()) {
        throw FileSystemWrapperException("Failed to create file: invalid file path " + filePath);
    }

    if (!isDirectory(parentDirectory.value())) {
        if (pathExists(parentDirectory.value())) {
            throw FileSystemWrapperException(
                "Failed to create file: parent path is not a directory " + parentDirectory.value()
            );
        }

        createDirectoryRecursive(parentDirectory.value());
    }

    const int fd = open(filePath.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, mode);

    if (fd < 0) {
        const int err = errno;
        throw FileSystemWrapperException(
            "Failed to create file: posix open file failed with " + std::string(std::strerror(err)));
    }

    if (close(fd) != 0) {
        const int err = errno;
        throw FileSystemWrapperException("Failed to close file after creation: " + std::string(std::strerror(err)));
    }
}

void FileSystemWrapper::createDirectoryRecursive(const std::string& path, const mode_t mode) {
    if (path.empty() || path.find('\0') != std::string::npos || containsInvalidPathComponents(path)) {
        throw FileSystemWrapperException("Failed to create directory recursively: invalid path " + path);
    }

    if (isDirectory(path)) {
        return;
    }

    std::string currentPath;
    currentPath.reserve(path.size());

    std::size_t pos = (path.front() == '/') ? 1 : 0;

    while (pos <= path.size()) {
        std::size_t nextSlash = path.find('/', pos);

        if (nextSlash == std::string::npos) {
            nextSlash = path.size();
        }

        if (nextSlash > pos) {
            currentPath = path.substr(0, nextSlash);

            if (!isDirectory(currentPath)) {
                createDirectory(currentPath, mode);
            }
        }

        pos = nextSlash + 1;
    }
}

void FileSystemWrapper::createDirectory(const std::string& path, const mode_t mode) {
    if (mkdir(path.c_str(), mode) == 0) {
        return;
    }

    const int err = errno;

    if (err == EEXIST && isDirectory(path)) {
        return;
    }

    throw FileSystemWrapperException("Failed to create directory with path " + path + ": " + std::strerror(err));
}

void FileSystemWrapper::removeFile(const std::string& path) {
    if (unlink(path.c_str()) == 0) {
        return;
    }

    const int err = errno;

    if (err == ENOENT) {
        return;
    }

    throw FileSystemWrapperException("Failed to remove file with path " + path + ": " + std::strerror(err));
}

void FileSystemWrapper::removeDirectory(const std::string& path) {
    if (rmdir(path.c_str()) == 0) {
        return;
    }

    const int err = errno;

    if (err == ENOENT) {
        return;
    }

    throw FileSystemWrapperException("Failed to remove directory with path " + path + ": " + std::strerror(err));
}

void FileSystemWrapper::removeDirectoryRecursive(const std::string& path) {
    if (path.empty() || path == "/" || containsInvalidPathComponents(path) || !isDirectory(path)) {
        throw FileSystemWrapperException("Failed to remove directory recursively: invalid path " + path);
    }

    using DirectoryHandle = std::unique_ptr<DIR, decltype(&closedir)>;

    const DirectoryHandle dir{opendir(path.c_str()), &closedir};

    if (!dir) {
        const int err = errno;
        throw FileSystemWrapperException(
            "Failed to open directory " + path + ": " + std::strerror(err));
    }

    while (true) {
        errno = 0;
        const dirent* entry = ::readdir(dir.get());

        if (entry == nullptr) {
            if (errno != 0) {
                const int err = errno;
                throw FileSystemWrapperException(
                    "Failed to read directory " + path + ": " + std::strerror(err));
            }

            break;
        }

        if (std::strcmp(entry->d_name, ".") == 0 ||
            std::strcmp(entry->d_name, "..") == 0) {
            continue;
        }

        const std::string fullPath = path + "/" + entry->d_name;

        struct stat st{};

        if (lstat(fullPath.c_str(), &st) != 0) {
            const int err = errno;
            throw FileSystemWrapperException(
                "Failed to get directory attributes for " + fullPath + ": " + std::strerror(err));
        }

        if (S_ISDIR(st.st_mode)) {
            removeDirectoryRecursive(fullPath);
        } else {
            if (unlink(fullPath.c_str()) != 0) {
                const int err = errno;
                throw FileSystemWrapperException(
                    "Failed to unlink " + fullPath + ": " + std::strerror(err));
            }
        }
    }

    if (rmdir(path.c_str()) != 0) {
        const int err = errno;
        throw FileSystemWrapperException(
            "Failed to remove directory " + path + ": " + std::strerror(err));
    }
}
