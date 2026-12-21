// Platform.h - тонкий слой переносимости (POSIX / Windows): отображение файлов в память, файловые дескрипторы экспорта, пауза потока.
// Android и Linux/macOS используют POSIX-ветку без изменений; ветка _WIN32 нужна для minidaw.dll десктопной сборки.
#pragma once
#include <chrono>
#include <cstddef>
#include <cstdint>
#include <thread>
#ifdef _WIN32
  #ifndef WIN32_LEAN_AND_MEAN
  #define WIN32_LEAN_AND_MEAN
  #endif
  #ifndef NOMINMAX
  #define NOMINMAX
  #endif
  #include <windows.h>
  #include <fcntl.h>
  #include <io.h>
  #include <sys/stat.h>
#else
  #include <fcntl.h>
  #include <sys/mman.h>
  #include <sys/stat.h>
  #include <unistd.h>
#endif

namespace mdaw { namespace plat {

inline void sleepMs(int ms) { std::this_thread::sleep_for(std::chrono::milliseconds(ms)); }

/** Отображение файла только для чтения: nullptr при ошибке или если файл короче bytes. */
inline void* mapReadOnly(const char* path, size_t bytes) {
#ifdef _WIN32
    HANDLE f = CreateFileA(path, GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE, nullptr, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (f == INVALID_HANDLE_VALUE) return nullptr;
    LARGE_INTEGER sz; if (!GetFileSizeEx(f, &sz) || (unsigned long long)sz.QuadPart < bytes) { CloseHandle(f); return nullptr; }
    HANDLE m = CreateFileMappingA(f, nullptr, PAGE_READONLY, 0, 0, nullptr); CloseHandle(f);
    if (!m) return nullptr;
    void* p = MapViewOfFile(m, FILE_MAP_READ, 0, 0, bytes); CloseHandle(m);   // представление держит отображение живым
    return p;
#else
    int fd = ::open(path, O_RDONLY); if (fd < 0) return nullptr;
    struct stat st{}; if (fstat(fd, &st) != 0 || (size_t)st.st_size < bytes) { ::close(fd); return nullptr; }
    void* p = mmap(nullptr, bytes, PROT_READ, MAP_SHARED, fd, 0); ::close(fd);
    return p == MAP_FAILED ? nullptr : p;
#endif
}
inline void unmap(void* p, size_t bytes) {
    if (!p) return;
#ifdef _WIN32
    (void)bytes; UnmapViewOfFile(p);
#else
    munmap(p, bytes);
#endif
}
/** Подсказка «страницы скоро понадобятся» (на Windows - просто касание страниц делает вызывающий код). */
inline void willNeed(void* p, size_t bytes) {
#ifdef _WIN32
    (void)p; (void)bytes;
#else
    madvise(p, bytes, MADV_WILLNEED);
#endif
}
inline size_t pageSize() {
#ifdef _WIN32
    SYSTEM_INFO si; GetSystemInfo(&si); return (size_t)si.dwPageSize;
#else
    return (size_t)sysconf(_SC_PAGESIZE);
#endif
}

// ---- файловые дескрипторы (экспорт WAV): int-дескриптор CRT на Windows, POSIX fd в остальных случаях
inline int fileCreate(const char* path) {
#ifdef _WIN32
    return _open(path, _O_RDWR | _O_CREAT | _O_TRUNC | _O_BINARY, _S_IREAD | _S_IWRITE);
#else
    return ::open(path, O_RDWR | O_CREAT | O_TRUNC, 0644);
#endif
}
inline long long fileWrite(int fd, const void* p, size_t n) {
#ifdef _WIN32
    return _write(fd, p, (unsigned)n);
#else
    return (long long)::write(fd, p, n);
#endif
}
inline long long fileSeekStart(int fd) {
#ifdef _WIN32
    return _lseeki64(fd, 0, SEEK_SET);
#else
    return (long long)::lseek(fd, 0, SEEK_SET);
#endif
}
inline void fileClose(int fd) {
#ifdef _WIN32
    _close(fd);
#else
    ::close(fd);
#endif
}

}}  // namespace mdaw::plat
