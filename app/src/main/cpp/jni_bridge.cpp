#include <jni.h>

#include <android/log.h>

#include <atomic>
#include <cerrno>
#include <cstring>
#include <exception>
#include <iostream>
#include <mutex>
#include <string>
#include <thread>

#include <poll.h>
#include <unistd.h>
#include <sys/socket.h>

#include "bitboard.h"
#include "misc.h"
#include "position.h"
#include "tune.h"
#include "uci.h"

namespace {

constexpr char kTag[] = "BoardOverlay";

int g_writeFd = -1;
int g_readFd = -1;
std::mutex g_readMu;
std::string g_pending;
std::thread g_worker;
std::atomic<bool> g_running{false};

void log_line(const char* text) {
    __android_log_print(ANDROID_LOG_DEBUG, kTag, "%s", text);
}

void close_fd(int& fd) {
    if (fd >= 0) {
        close(fd);
        fd = -1;
    }
}

void engine_main() {
    using namespace Stockfish;
    try {
        Bitboards::init();
        Position::init();
        char arg0[] = "stockfish";
        char* argv[] = {arg0, nullptr};
        UCIEngine uci(1, argv);
        Tune::init(uci.engine_options());
        uci.loop();
        log_line("uci loop returned");
    } catch (const std::exception& e) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "uci exception %s", e.what());
    } catch (...) {
        log_line("uci exception");
    }
    log_line("jni: uci loop exited");
    g_running = false;
}

jboolean nativeInit(JNIEnv*, jobject) {
    log_line("jni: init called");
    if (g_running.load()) {
        return JNI_TRUE;
    }
    if (g_worker.joinable()) {
        g_worker.join();
    }

    int input[2] = {-1, -1};
    int output[2] = {-1, -1};
    if (socketpair(AF_UNIX, SOCK_STREAM, 0, input) != 0 ||
        socketpair(AF_UNIX, SOCK_STREAM, 0, output) != 0) {
        log_line("jni: socketpair failed");
        close_fd(input[0]);
        close_fd(input[1]);
        close_fd(output[0]);
        close_fd(output[1]);
        return JNI_FALSE;
    }

    if (dup2(input[0], STDIN_FILENO) < 0 || dup2(output[0], STDOUT_FILENO) < 0) {
        log_line("jni: dup2 failed");
        close_fd(input[0]);
        close_fd(input[1]);
        close_fd(output[0]);
        close_fd(output[1]);
        return JNI_FALSE;
    }
    close_fd(input[0]);
    close_fd(output[0]);

    setvbuf(stdin, nullptr, _IONBF, 0);
    setvbuf(stdout, nullptr, _IOLBF, 0);
    std::ios::sync_with_stdio(true);
    std::cin.tie(nullptr);
    std::cout << std::unitbuf;

    {
        std::lock_guard<std::mutex> lock(g_readMu);
        g_pending.clear();
        close_fd(g_writeFd);
        close_fd(g_readFd);
        g_writeFd = input[1];
        g_readFd = output[1];
    }

    g_running = true;
    g_worker = std::thread(engine_main);
    log_line("nativeInit socketpair ok, uci thread started");
    return JNI_TRUE;
}

void nativeSend(JNIEnv* env, jobject, jstring command) {
    if (command == nullptr || g_writeFd < 0) {
        return;
    }
    const char* chars = env->GetStringUTFChars(command, nullptr);
    if (chars == nullptr) {
        return;
    }
    std::string line(chars);
    env->ReleaseStringUTFChars(command, chars);
    if (line.empty() || line.back() != '\n') {
        line.push_back('\n');
    }
    const char* data = line.data();
    size_t left = line.size();
    while (left > 0) {
        ssize_t n = write(g_writeFd, data, left);
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            log_line("nativeSend write failed");
            return;
        }
        data += n;
        left -= static_cast<size_t>(n);
    }
}

jstring nativeRead(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(g_readMu);
    if (g_readFd < 0) {
        return nullptr;
    }
    const int timeoutMs = 200;
    while (g_pending.find('\n') == std::string::npos) {
        pollfd pfd{};
        pfd.fd = g_readFd;
        pfd.events = POLLIN;
        int rc = poll(&pfd, 1, timeoutMs);
        if (rc <= 0) {
            return nullptr;
        }
        char buf[1024];
        ssize_t n = read(g_readFd, buf, sizeof(buf));
        if (n <= 0) {
            return nullptr;
        }
        g_pending.append(buf, buf + n);
    }
    const auto pos = g_pending.find('\n');
    std::string line = g_pending.substr(0, pos);
    g_pending.erase(0, pos + 1);
    if (!line.empty() && line.back() == '\r') {
        line.pop_back();
    }
    return env->NewStringUTF(line.c_str());
}

void nativeStop(JNIEnv*, jobject) {
    if (g_writeFd >= 0) {
        const char quit[] = "quit\n";
        write(g_writeFd, quit, sizeof(quit) - 1);
        close_fd(g_writeFd);
    }
    log_line("nativeStop");
}

JNINativeMethod kMethods[] = {
    {"nativeInit", "()Z", reinterpret_cast<void*>(nativeInit)},
    {"nativeSend", "(Ljava/lang/String;)V", reinterpret_cast<void*>(nativeSend)},
    {"nativeRead", "()Ljava/lang/String;", reinterpret_cast<void*>(nativeRead)},
    {"nativeStop", "()V", reinterpret_cast<void*>(nativeStop)},
};

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || env == nullptr) {
        return JNI_ERR;
    }
    jclass cls = env->FindClass("com/example/boardoverlay/EngineBridge");
    if (cls == nullptr) {
        return JNI_ERR;
    }
    if (env->RegisterNatives(cls, kMethods, sizeof(kMethods) / sizeof(kMethods[0])) != 0) {
        return JNI_ERR;
    }
    return JNI_VERSION_1_6;
}
