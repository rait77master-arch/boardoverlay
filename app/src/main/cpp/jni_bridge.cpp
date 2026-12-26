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

#include <fcntl.h>
#include <poll.h>
#include <unistd.h>
#include <sys/socket.h>
#include <sys/stat.h>

#include "bitboard.h"
#include "misc.h"
#include "position.h"
#include "tune.h"
#include "uci.h"

namespace {

constexpr char kTag[] = "BoardOverlay";
constexpr char kCrash[] = "/data/user/0/com.example.boardoverlay/files/crash.txt";

int g_writeFd = -1;
int g_readFd = -1;
std::mutex g_readMu;
std::string g_pending;
std::atomic<bool> g_running{false};
char g_arg0[] = "stockfish";

void crash_note(const char* text) {
    __android_log_print(ANDROID_LOG_DEBUG, kTag, "%s", text);
    int fd = open(kCrash, O_WRONLY | O_CREAT | O_APPEND, 0644);
    if (fd >= 0) {
        write(fd, text, strlen(text));
        write(fd, "\n", 1);
        close(fd);
    }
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
        char* argv_arr[2] = {g_arg0, nullptr};
        int argc = 1;
        std::string info = engine_info(true);
        crash_note(("id name " + info).c_str());
        crash_note("nnue=yes net=assets/nn-1c0000000000.nnue via EvalFile (embedding off)");
        Bitboards::init();
        Position::init();
        crash_note("before UCI::loop");
        UCIEngine uci(argc, argv_arr);
        Tune::init(uci.engine_options());
        uci.loop();
        crash_note("after UCI::loop");
    } catch (const std::exception& e) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "uci exception %s", e.what());
        crash_note("uci exception");
    } catch (...) {
        crash_note("uci exception");
    }
    crash_note("jni: uci loop exited");
    g_running = false;
}

jboolean nativeInit(JNIEnv*, jobject) {
    crash_note("nativeInit entered");
    try {
        if (g_running.load()) {
            crash_note("nativeInit already running");
            return JNI_TRUE;
        }
        int input[2] = {-1, -1};
        int output[2] = {-1, -1};
        int rcIn = socketpair(AF_UNIX, SOCK_STREAM, 0, input);
        int rcOut = socketpair(AF_UNIX, SOCK_STREAM, 0, output);
        __android_log_print(ANDROID_LOG_DEBUG, kTag, "socketpair rc %d %d errno %d", rcIn, rcOut, errno);
        if (rcIn != 0 || rcOut != 0) {
            crash_note("jni: socketpair failed");
            close_fd(input[0]);
            close_fd(input[1]);
            close_fd(output[0]);
            close_fd(output[1]);
            return JNI_FALSE;
        }
        int d0 = dup2(input[0], STDIN_FILENO);
        int d1 = dup2(output[0], STDOUT_FILENO);
        __android_log_print(ANDROID_LOG_DEBUG, kTag, "dup2 rc %d %d errno %d", d0, d1, errno);
        if (d0 < 0 || d1 < 0) {
            crash_note("jni: dup2 failed");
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
        std::thread(engine_main).detach();
        crash_note("uci loop thread started");
        return JNI_TRUE;
    } catch (...) {
        crash_note("nativeInit exception");
        g_running = false;
        return JNI_FALSE;
    }
}

void nativeSend(JNIEnv* env, jobject, jstring command) {
    if (command == nullptr || g_writeFd < 0) {
        crash_note("nativeSend dropped");
        return;
    }
    const char* chars = env->GetStringUTFChars(command, nullptr);
    if (chars == nullptr) {
        crash_note("nativeSend null chars");
        return;
    }
    __android_log_print(ANDROID_LOG_DEBUG, kTag, "nativeSend %s", chars);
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
            crash_note("nativeSend write failed");
            return;
        }
        data += n;
        left -= static_cast<size_t>(n);
    }
}

jstring nativeRead(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(g_readMu);
    if (g_readFd < 0) {
        __android_log_print(ANDROID_LOG_DEBUG, kTag, "nativeRead rc closed");
        return nullptr;
    }
    const int timeoutMs = 200;
    while (g_pending.find('\n') == std::string::npos) {
        pollfd pfd{};
        pfd.fd = g_readFd;
        pfd.events = POLLIN;
        int rc = poll(&pfd, 1, timeoutMs);
        if (rc <= 0) {
            __android_log_print(ANDROID_LOG_DEBUG, kTag, "nativeRead rc %d", rc);
            return nullptr;
        }
        char buf[1024];
        ssize_t n = read(g_readFd, buf, sizeof(buf));
        __android_log_print(ANDROID_LOG_DEBUG, kTag, "nativeRead rc %zd", n);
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
    crash_note("nativeStop");
    if (g_writeFd >= 0) {
        const char quit[] = "quit\n";
        write(g_writeFd, quit, sizeof(quit) - 1);
        close_fd(g_writeFd);
    }
}

JNINativeMethod kMethods[] = {
    {"nativeInit", "()Z", reinterpret_cast<void*>(nativeInit)},
    {"nativeSend", "(Ljava/lang/String;)V", reinterpret_cast<void*>(nativeSend)},
    {"nativeRead", "()Ljava/lang/String;", reinterpret_cast<void*>(nativeRead)},
    {"nativeStop", "()V", reinterpret_cast<void*>(nativeStop)},
};

__attribute__((constructor)) void so_ctor() {
    crash_note("so ctor");
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    __android_log_print(ANDROID_LOG_DEBUG, "BoardOverlay", "JNI_OnLoad");
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || env == nullptr) {
        __android_log_print(ANDROID_LOG_DEBUG, "BoardOverlay", "JNI_OnLoad GetEnv failed");
        return -1;
    }
    jclass cls = env->FindClass("com/example/boardoverlay/EngineBridge");
    if (cls == nullptr) {
        __android_log_print(ANDROID_LOG_DEBUG, "BoardOverlay", "JNI_OnLoad class missing");
        return -1;
    }
    jint rc = env->RegisterNatives(cls, kMethods, sizeof(kMethods) / sizeof(kMethods[0]));
    __android_log_print(ANDROID_LOG_DEBUG, "BoardOverlay", "RegisterNatives %d", rc);
    if (rc < 0) {
        return -1;
    }
    return JNI_VERSION_1_6;
}
