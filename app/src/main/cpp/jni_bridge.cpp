#include <jni.h>

#include <android/log.h>

#include <atomic>
#include <cerrno>
#include <cstdio>
#include <cstring>
#include <exception>
#include <iostream>
#include <mutex>
#include <string>
#include <thread>

#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <unistd.h>
#include <unwind.h>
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
std::atomic<bool> g_running{false};
std::atomic<bool> g_initialized{false};
std::thread g_thread;
char g_arg0[] = "stockfish";
char g_nativePath[512] = "/data/user/0/com.example.boardoverlay/files/native_steps.txt";

struct IoBuf {
    int inFd = -1;
    int outFd = -1;
    char inStorage[8192]{};
    char outStorage[8192]{};
};

class PipeStreambuf : public std::streambuf {
public:
    explicit PipeStreambuf(IoBuf& io) : io(io) {
        setg(io.inStorage, io.inStorage, io.inStorage);
        setp(io.outStorage, io.outStorage + sizeof(io.outStorage));
    }

protected:
    int_type overflow(int_type c) override {
        if (sync() == -1) {
            return traits_type::eof();
        }
        if (c != traits_type::eof()) {
            *pptr() = traits_type::to_char_type(c);
            pbump(1);
        }
        return c;
    }

    int sync() override {
        const size_t n = static_cast<size_t>(pptr() - pbase());
        if (n == 0) {
            return 0;
        }
        const char* data = pbase();
        size_t left = n;
        while (left > 0) {
            ssize_t w = write(io.outFd, data, left);
            if (w < 0) {
                if (errno == EINTR) {
                    continue;
                }
                return -1;
            }
            data += w;
            left -= static_cast<size_t>(w);
        }
        setp(io.outStorage, io.outStorage + sizeof(io.outStorage));
        return 0;
    }

    int_type underflow() override {
        if (gptr() < egptr()) {
            return traits_type::to_int_type(*gptr());
        }
        ssize_t n = read(io.inFd, io.inStorage, sizeof(io.inStorage));
        if (n <= 0) {
            return traits_type::eof();
        }
        setg(io.inStorage, io.inStorage, io.inStorage + n);
        return traits_type::to_int_type(*gptr());
    }

private:
    IoBuf& io;
};

IoBuf g_io;
PipeStreambuf* g_pipe = nullptr;

void nstep(const char* text) {
    __android_log_print(ANDROID_LOG_DEBUG, kTag, "%s", text);
    FILE* f = fopen(g_nativePath, "a");
    if (f != nullptr) {
        fprintf(f, "%s\n", text);
        fflush(f);
        fclose(f);
    }
}

struct Trace {
    int fd;
    int n;
};

_Unwind_Reason_Code unwind_cb(_Unwind_Context* ctx, void* arg) {
    auto* t = static_cast<Trace*>(arg);
    if (t->fd < 0 || t->n > 32) {
        return _URC_END_OF_STACK;
    }
    uintptr_t ip = _Unwind_GetIP(ctx);
    char line[80];
    int m = snprintf(line, sizeof(line), "  #%d %p\n", t->n, reinterpret_cast<void*>(ip));
    if (m > 0) {
        write(t->fd, line, static_cast<size_t>(m));
    }
    t->n++;
    return _URC_NO_REASON;
}

void on_signal(int sig, siginfo_t* info, void*) {
    int fd = open(g_nativePath, O_WRONLY | O_CREAT | O_APPEND, 0644);
    char head[160];
    int n = snprintf(
        head,
        sizeof(head),
        "SIGNAL %d addr %p\n",
        sig,
        info != nullptr ? info->si_addr : nullptr
    );
    if (fd >= 0 && n > 0) {
        write(fd, head, static_cast<size_t>(n));
    }
    Trace trace{fd, 0};
    _Unwind_Backtrace(unwind_cb, &trace);
    if (fd >= 0) {
        close(fd);
    }
    _exit(sig == SIGABRT ? 134 : 139);
}

void install_signals() {
    struct sigaction sa {};
    sa.sa_sigaction = on_signal;
    sa.sa_flags = SA_SIGINFO;
    sigaction(SIGSEGV, &sa, nullptr);
    sigaction(SIGABRT, &sa, nullptr);
    sigaction(SIGBUS, &sa, nullptr);
    sigaction(SIGILL, &sa, nullptr);
    sigaction(SIGFPE, &sa, nullptr);
    nstep("signal handlers installed");
}

void close_fd(int& fd) {
    if (fd >= 0) {
        close(fd);
        fd = -1;
    }
}

void request_quit() {
    if (g_writeFd < 0) {
        return;
    }
    const char quit[] = "quit\n";
    const char* data = quit;
    size_t left = sizeof(quit) - 1;
    while (left > 0) {
        ssize_t n = write(g_writeFd, data, left);
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            break;
        }
        data += n;
        left -= static_cast<size_t>(n);
    }
}

void reset_engine_io() {
    request_quit();
    close_fd(g_writeFd);
    if (g_io.inFd >= 0) {
        shutdown(g_io.inFd, SHUT_RDWR);
    }
    std::atomic<bool> drain{true};
    std::thread reader([&drain] {
        while (drain.load()) {
            if (g_readFd < 0) {
                break;
            }
            pollfd pfd{};
            pfd.fd = g_readFd;
            pfd.events = POLLIN;
            int rc = poll(&pfd, 1, 50);
            if (rc > 0) {
                char buf[4096];
                ssize_t n = read(g_readFd, buf, sizeof(buf));
                if (n < 0 && errno == EINTR) {
                    continue;
                }
                if (n <= 0) {
                    break;
                }
            }
        }
    });
    if (g_thread.joinable()) {
        g_thread.join();
    }
    drain = false;
    if (g_io.outFd >= 0) {
        shutdown(g_io.outFd, SHUT_RDWR);
    }
    if (reader.joinable()) {
        reader.join();
    }
    close_fd(g_io.inFd);
    close_fd(g_io.outFd);
    close_fd(g_readFd);
    {
        std::lock_guard<std::mutex> lock(g_readMu);
        g_pending.clear();
    }
    g_running = false;
    g_initialized = false;
}

void engine_main() {
    using namespace Stockfish;
    try {
        char* argv_arr[2] = {g_arg0, nullptr};
        int argc = 1;
        std::string info = engine_info(true);
        nstep(("id name " + info).c_str());
        nstep("nnue=yes EvalFile=nn-1c0000000000.nnue EvalFileSmall=nn-37f18f62d772.nnue");
        Bitboards::init();
        Position::init();
        nstep("before UCI::loop");
        UCIEngine uci(argc, argv_arr);
        Tune::init(uci.engine_options());
        uci.loop();
        nstep("after UCI::loop");
    } catch (const std::exception& e) {
        nstep("uci exception");
        __android_log_print(ANDROID_LOG_ERROR, kTag, "uci exception %s", e.what());
    } catch (...) {
        nstep("uci exception");
    }
    nstep("jni: uci loop exited");
    g_running = false;
}

jboolean nativeInit(JNIEnv* env, jobject, jstring logDir) {
    nstep("nativeInit entered");
    try {
        if (g_initialized.load() || g_running.load() || g_thread.joinable()) {
            nstep("nativeInit restart");
            reset_engine_io();
        }
        if (logDir != nullptr) {
            const char* dir = env->GetStringUTFChars(logDir, nullptr);
            if (dir != nullptr) {
                snprintf(g_nativePath, sizeof(g_nativePath), "%s/native_steps.txt", dir);
                env->ReleaseStringUTFChars(logDir, dir);
            }
        }
        int input[2] = {-1, -1};
        int output[2] = {-1, -1};
        int rcIn = socketpair(AF_UNIX, SOCK_STREAM, 0, input);
        int rcOut = socketpair(AF_UNIX, SOCK_STREAM, 0, output);
        __android_log_print(ANDROID_LOG_DEBUG, kTag, "socketpair rc %d %d", rcIn, rcOut);
        if (rcIn != 0 || rcOut != 0) {
            nstep("socketpair failed");
            close_fd(input[0]);
            close_fd(input[1]);
            close_fd(output[0]);
            close_fd(output[1]);
            return JNI_FALSE;
        }
        g_io.inFd = input[0];
        g_io.outFd = output[0];
        if (g_pipe == nullptr) {
            g_pipe = new PipeStreambuf(g_io);
        }
        std::cin.rdbuf(g_pipe);
        std::cout.rdbuf(g_pipe);
        std::cin.tie(nullptr);
        std::cout << std::unitbuf;
        {
            std::lock_guard<std::mutex> lock(g_readMu);
            g_pending.clear();
            g_writeFd = input[1];
            g_readFd = output[1];
        }
        g_running = true;
        g_initialized = true;
        g_thread = std::thread(engine_main);
        nstep("uci loop thread started");
        return JNI_TRUE;
    } catch (...) {
        nstep("nativeInit exception");
        return JNI_FALSE;
    }
}

void nativeSend(JNIEnv* env, jobject, jstring command) {
    if (command == nullptr || g_writeFd < 0) {
        nstep("nativeSend dropped");
        return;
    }
    const char* chars = env->GetStringUTFChars(command, nullptr);
    if (chars == nullptr) {
        nstep("nativeSend null");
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
            nstep("nativeSend write failed");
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
    nstep("nativeStop");
    request_quit();
    close_fd(g_writeFd);
}

JNINativeMethod kMethods[] = {
    {"nativeInit", "(Ljava/lang/String;)Z", reinterpret_cast<void*>(nativeInit)},
    {"nativeSend", "(Ljava/lang/String;)V", reinterpret_cast<void*>(nativeSend)},
    {"nativeRead", "()Ljava/lang/String;", reinterpret_cast<void*>(nativeRead)},
    {"nativeStop", "()V", reinterpret_cast<void*>(nativeStop)},
};

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    __android_log_print(ANDROID_LOG_DEBUG, "BoardOverlay", "JNI_OnLoad");
    install_signals();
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
