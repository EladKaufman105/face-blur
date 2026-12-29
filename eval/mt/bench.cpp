// One line at a time on one worker: bench config.yml [pivot-config.yml] < lines. Prints ms<TAB>text.
#include <sys/resource.h>
#include <chrono>
#include <iostream>
#include "translator/parser.h"
#include "translator/response.h"
#include "translator/response_options.h"
#include "translator/service.h"

int main(int argc, char **argv) {
  using namespace marian::bergamot;
  using Clock = std::chrono::steady_clock;
  auto ms = [](Clock::time_point t) { return std::chrono::duration<double, std::milli>(Clock::now() - t).count(); };
  AsyncService::Config config;
  config.numWorkers = 1;
  AsyncService service(config);
  auto start = Clock::now();
  auto first = service.createCompatibleModel(parseOptionsFromFilePath(argv[1]));
  std::shared_ptr<TranslationModel> second;
  if (argc > 2) second = service.createCompatibleModel(parseOptionsFromFilePath(argv[2]));
  std::cerr << "load_ms " << ms(start) << std::endl;
  std::string line;
  while (std::getline(std::cin, line)) {
    auto t = Clock::now();
    std::promise<Response> promise;
    auto future = promise.get_future();
    auto callback = [&promise](Response &&r) { promise.set_value(std::move(r)); };
    std::string input = line;
    if (second)
      service.pivot(first, second, std::move(input), callback, ResponseOptions());
    else
      service.translate(first, std::move(input), callback, ResponseOptions());
    Response response = future.get();
    std::cout << ms(t) << "\t" << response.target.text << std::endl;
  }
  rusage u;
  getrusage(RUSAGE_SELF, &u);
  std::cerr << "maxrss_kb " << u.ru_maxrss << std::endl;
}
