// One translation direction, or two through English, on Bergamot's blocking service: everything
// runs on the calling thread. The models are freed with it. Throws on any error.
#pragma once

#include <memory>
#include <string>
#include <utility>
#include <vector>

#include "common/logging.h"
#include "translator/parser.h"
#include "translator/response.h"
#include "translator/response_options.h"
#include "translator/service.h"

namespace onit {

class Engine {
  public:
    // [first] and [second] (null for one direction) are Marian settings, as YAML.
    Engine(const std::string &first, const std::string *second) {
        // Marian would abort the process on an error; it is told to throw instead.
        marian::setThrowExceptionOnAbort(true);
        first_ = load(first);
        if (second) second_ = load(*second);
    }

    std::string translate(std::string text) {
        std::vector<std::string> sources{std::move(text)};
        std::vector<marian::bergamot::ResponseOptions> options(1);
        auto responses = second_ ? service_.pivotMultiple(first_, second_, std::move(sources), options)
                                 : service_.translateMultiple(first_, std::move(sources), options);
        return responses.at(0).target.text;
    }

  private:
    using Model = std::shared_ptr<marian::bergamot::TranslationModel>;

    static Model load(const std::string &config) {
        auto options = marian::bergamot::parseOptionsFromString(config, /*validate=*/true);
        return std::make_shared<marian::bergamot::TranslationModel>(options);
    }

    marian::bergamot::BlockingService service_{marian::bergamot::BlockingService::Config{}};
    Model first_;
    Model second_;
};

}  // namespace onit
