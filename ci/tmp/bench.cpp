// translate_bench config.yml [second.yml] < lines: one line per call, as the app does. Prints ms<TAB>text.
#include <sys/resource.h>

#include <chrono>
#include <fstream>
#include <iostream>
#include <sstream>

#include "engine.h"

static std::string slurp(const char *path) {
    std::ifstream in(path);
    std::stringstream s;
    s << in.rdbuf();
    return s.str();
}

int main(int argc, char **argv) {
    using Clock = std::chrono::steady_clock;
    auto ms = [](Clock::time_point t) { return std::chrono::duration<double, std::milli>(Clock::now() - t).count(); };
    auto start = Clock::now();
    const std::string first = slurp(argv[1]);
    const std::string second = argc > 2 ? slurp(argv[2]) : "";
    onit::Engine engine(first, argc > 2 ? &second : nullptr);
    std::cerr << "load_ms " << ms(start) << std::endl;
    std::string line;
    while (std::getline(std::cin, line)) {
        auto t = Clock::now();
        const std::string out = engine.translate(line);
        std::cout << ms(t) << "\t" << out << std::endl;
    }
    rusage u;
    getrusage(RUSAGE_SELF, &u);
    std::cerr << "maxrss_kb " << u.ru_maxrss << std::endl;
}
