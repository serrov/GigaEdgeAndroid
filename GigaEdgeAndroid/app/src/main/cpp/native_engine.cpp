// Stage 10 JNI bridge between the Android app and the local Giga Edge SDK.
//
// The Kotlin side owns AudioRecord/AudioTrack. This file owns the graph runtimes:
//   * core + spotter + offline_assistant + asr + eou + tts + function_calling (local LLM dialogue, llama.cpp);
//   * local mode (no MCP URL): the Stage 7 local dialogue graph (config.local_dialogue.yaml), no scene,
//     no tools, no MCP connection and no network I/O; any tool call emitted by the model is turned into an error;
//   * Test MCP mode (Stage 9, explicit opt-in from the app): the upstream Home Assistant graph
//     (function_calling/model/config.yaml + core/config.yaml with the `mcp` environment) connected over Streamable
//     HTTP (mcp_http + web_transport_curl) to a user-provided test endpoint, normally the virtual_house
//     `http://<LAN-IP>:8124/api/mcp/assist`. No token is sent, no Home Assistant is involved; tool names and compact
//     results are logged, user speech and secrets are not;
//   * Home Assistant mode (Stage 10, explicit opt-in from the app): the same upstream graph connected to the real
//     Home Assistant MCP Server (https://<host>/api/mcp/assist) over HTTPS with the Long-Lived Access Token in the
//     `Authorization: Bearer ...` header. The token and all headers are never logged; the CA bundle path is passed
//     from the app (Mozilla CA bundle extracted from assets) via CurlWebTransportOptions::ca_info;
//   * Test MCP and Home Assistant can never be enabled at the same time (checked here and in Kotlin);
//   * PCM16 16 kHz chunks are converted to float and pushed as one 50 ms tick;
//   * the recognized text and the session reply are exposed as polled events;
//   * TTS audio (SynthesizedAudio) is converted to PCM16 and exposed as polled chunks.

#include <jni.h>

#include <android/log.h>

#include "giga_edge/lib/data_reader/file_path.h"
#include "giga_edge/lib/runtime/runtime.h"
#include "giga_edge/lib/runtime_manager/runtime_manager.h"
#include "giga_edge/modules/assistant_core/contracts/session.h"
#include "giga_edge/modules/assistant_core/contracts/types.h"
#include "giga_edge/modules/mcp/capability.h"
#include "giga_edge/modules/mcp/connection.h"
#include "giga_edge/modules/mcp_http/http_connection.h"
#include "giga_edge/modules/spotter/spotter_event.h"
#include "giga_edge/modules/tts/synthesized_audio.h"
#include "giga_edge/modules/web_transport_curl/curl_web_transport.h"
#include "giga_edge/nodes/registration.h"

#include <json/json.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <filesystem>
#include <fstream>
#include <functional>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <thread>
#include <unordered_set>
#include <utility>
#include <vector>

namespace {

constexpr char kLogTag[] = "GigaEdgeNative";
constexpr int kSampleRateHz = 16000;
constexpr int kChunkSamples = kSampleRateHz * 50 / 1000; // 800 samples = 50 ms = one graph tick
constexpr std::size_t kMaxQueuedEvents = 256;

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, kLogTag, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, kLogTag, __VA_ARGS__)

using namespace giga_edge;

// `giga_edge::ReadPart` lives in the model_layout library, which is not part of the
// shared runtime (only the demo links it). The single-part logic is small and stable,
// so it is reproduced here to avoid depending on that internal library.
Json::Value ReadJson(const std::filesystem::path& path) {
  std::ifstream file(path);
  if (!file) {
    throw std::runtime_error("no metadata: " + Utf8Path(path));
  }
  if (std::filesystem::file_size(path) > 65536) {
    throw std::runtime_error("model metadata is too large: " + Utf8Path(path));
  }
  Json::CharReaderBuilder builder;
  builder["rejectDupKeys"] = true;
  builder["failIfExtra"] = true;
  std::string errors;
  Json::Value root;
  if (!Json::parseFromStream(builder, file, &root, &errors) || !root.isObject()) {
    throw std::runtime_error("bad " + Utf8Path(path) + ": " + errors);
  }
  return root;
}

RuntimePart ReadPartMeta(const std::filesystem::path& dir, const std::string& id) {
  if (!std::filesystem::is_directory(dir)) {
    throw std::runtime_error("no part directory: " + Utf8Path(dir));
  }
  const auto meta = dir / "meta.json";
  const auto root = ReadJson(meta);
  const auto& versions = root["versions"];
  if (!versions.isObject()) {
    throw std::runtime_error("bad " + Utf8Path(meta) + ": 'versions' is not an object");
  }
  std::unordered_map<std::string, SubmodelVersion> parsed_versions;
  for (const auto& version : versions.getMemberNames()) {
    if (!versions[version].isString()) {
      throw std::runtime_error("bad " + Utf8Path(meta) + ": version '" + version + "' is not a config path");
    }
    parsed_versions.emplace(version, SubmodelVersion{versions[version].asString()});
  }
  if (parsed_versions.empty()) {
    throw std::runtime_error("bad " + Utf8Path(meta) + ": no versions");
  }

  std::string data_path;
  if (const auto model_dir = dir / "model"; std::filesystem::is_directory(model_dir)) {
    data_path = Utf8Path(model_dir);
  } else {
    data_path = Utf8Path(dir / "model.tar");
  }

  RuntimePart part;
  part.id = id;
  part.data = ModelFileData{std::move(data_path)};
  part.versions = std::move(parsed_versions);
  part.deferred = true;
  return part;
}

struct UiEvent {
  std::string kind;
  std::string text;
};

const char* SessionSourceName(AssistantSessionEvent::Source source);

struct TtsChunk {
  std::vector<int16_t> pcm;
  int sample_rate = 0;
};

std::mutex g_error_mutex;
std::string g_last_error;

void SetLastError(const std::string& message) {
  std::lock_guard<std::mutex> lock(g_error_mutex);
  g_last_error = message;
}

constexpr char kTestMcpServerId[] = "test_mcp";
constexpr char kHomeAssistantServerId[] = "ha";
// App-managed copy of function_calling/model/config.yaml with ha_catalog.current_room applied.
// Must match RuntimeConfigOverrides.MCP_ROOM_CONFIG_NAME.
constexpr char kMcpRoomConfigName[] = "config.gigaedge.mcp.yaml";
// App-managed local dialogue config with ReplyStyle system prompt.
constexpr char kLocalStyleConfigName[] = "config.gigaedge.local.yaml";
// App-managed offline_assistant config with the conversation-window session timer.
constexpr char kContinuationConfigName[] = "config.gigaedge.continuation.yaml";
// App-managed spotter config with the selected wake-word sensitivity threshold.
constexpr char kSpotterConfigName[] = "config.gigaedge.spotter.yaml";

int64_t SteadyNowMs() {
  return std::chrono::duration_cast<std::chrono::milliseconds>(
    std::chrono::steady_clock::now().time_since_epoch()
  ).count();
}

const char* SpotterEventTypeName(int value) {
  switch (static_cast<SpotterEventType>(value)) {
    case SpotterEventType::NONE: return "NONE";
    case SpotterEventType::SUBACTIVATION: return "SUBACTIVATION";
    case SpotterEventType::ACTIVATION: return "ACTIVATION";
    case SpotterEventType::DISABLED: return "DISABLED";
    case SpotterEventType::QUICK_COMMAND: return "QUICK_COMMAND";
  }
  return "UNKNOWN";
}
constexpr std::size_t kMcpConnectTimeoutMs = 8000;
constexpr std::size_t kHaConnectTimeoutMs = 15000;

// One-line UTF-8-safe truncation for technical logs.
std::string CompactText(const std::string& text, std::size_t max_bytes) {
  std::string out;
  out.reserve(std::min(text.size(), max_bytes) + 3);
  for (const char c : text) {
    out.push_back((c == '\n' || c == '\r' || c == '\t') ? ' ' : c);
  }
  if (out.size() <= max_bytes) {
    return out;
  }
  std::size_t cut = max_bytes;
  while (cut > 0 && (static_cast<unsigned char>(out[cut]) & 0xC0) == 0x80) {
    --cut;
  }
  out.resize(cut);
  out += "...";
  return out;
}

// Log-safe endpoint: only scheme://host[:port], without userinfo, path or query (no secrets to logcat).
std::string SafeEndpoint(const std::string& url) {
  const auto scheme_end = url.find("://");
  if (scheme_end == std::string::npos) {
    return "?";
  }
  const std::string scheme = url.substr(0, scheme_end);
  std::string rest = url.substr(scheme_end + 3);
  const auto cut = rest.find_first_of("/?#");
  if (cut != std::string::npos) {
    rest.resize(cut);
  }
  const auto at = rest.rfind('@');
  if (at != std::string::npos) {
    rest = rest.substr(at + 1);
  }
  return scheme + "://" + rest;
}

std::string JsonLine(const Json::Value& value, std::size_t max_bytes) {
  Json::FastWriter writer;
  std::string text = writer.write(value);
  while (!text.empty() && (text.back() == '\n' || text.back() == '\r')) {
    text.pop_back();
  }
  return CompactText(text, max_bytes);
}

enum class McpMode { LOCAL, TEST_MCP, HOME_ASSISTANT };

std::string TrimCopy(const std::string& text) {
  std::size_t begin = 0;
  std::size_t end = text.size();
  while (begin < end && (text[begin] == ' ' || text[begin] == '\t' || text[begin] == '\r' || text[begin] == '\n')) {
    ++begin;
  }
  while (end > begin && (text[end - 1] == ' ' || text[end - 1] == '\t' || text[end - 1] == '\r' || text[end - 1] == '\n')) {
    --end;
  }
  return text.substr(begin, end - begin);
}

// Extracts entity captions from the Home Assistant Assist context snapshot (the same plain-text format the
// virtual house implements): "- names: <name>" followed by "domain:" and "areas:" lines. Never throws, never logs
// the snapshot text itself; only short captions are kept for the settings screen.
std::vector<std::string> ParseContextEntities(const std::string& text) {
  std::vector<std::string> entities;
  std::string names;
  std::string domain;
  std::string areas;
  auto flush = [&]() {
    if (!names.empty() && entities.size() < 80) {
      std::string caption = CompactText(names, 60);
      std::string details;
      if (!domain.empty()) {
        details = CompactText(domain, 24);
      }
      if (!areas.empty()) {
        if (!details.empty()) {
          details += ", ";
        }
        details += CompactText(areas, 40);
      }
      if (!details.empty()) {
        caption += " (" + details + ")";
      }
      entities.push_back(std::move(caption));
    }
    names.clear();
    domain.clear();
    areas.clear();
  };
  std::size_t pos = 0;
  while (pos <= text.size()) {
    const std::size_t newline = text.find('\n', pos);
    std::string line = text.substr(pos, newline == std::string::npos ? std::string::npos : newline - pos);
    if (!line.empty() && line.back() == '\r') {
      line.pop_back();
    }
    const std::string trimmed = TrimCopy(line);
    if (trimmed.rfind("- names:", 0) == 0) {
      flush();
      names = TrimCopy(trimmed.substr(8));
    } else if (!names.empty() && trimmed.rfind("domain:", 0) == 0) {
      domain = TrimCopy(trimmed.substr(7));
    } else if (!names.empty() && trimmed.rfind("areas:", 0) == 0) {
      areas = TrimCopy(trimmed.substr(6));
    }
    if (newline == std::string::npos) {
      break;
    }
    pos = newline + 1;
  }
  flush();
  return entities;
}

struct ContextArea {
  std::string id;
  std::string name;
  bool stable_id = false;
};

std::string CollapseSpaces(const std::string& text) {
  std::string out;
  bool pending_space = false;
  for (const char ch : text) {
    if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') {
      pending_space = !out.empty();
      continue;
    }
    if (pending_space) {
      out.push_back(' ');
      pending_space = false;
    }
    out.push_back(ch);
  }
  return out;
}

// The context snapshot carries only area names (no stable HA area_id). Use a normalized lower-case
// name as the id; UTF-8 Cyrillic А-Я/Ё are lowercased alongside ASCII.
std::string NormalizeAreaId(const std::string& text) {
  const std::string collapsed = CollapseSpaces(text);
  std::string out;
  out.reserve(collapsed.size());
  for (std::size_t i = 0; i < collapsed.size();) {
    const unsigned char c = static_cast<unsigned char>(collapsed[i]);
    if (c >= 'A' && c <= 'Z') {
      out.push_back(static_cast<char>(c - 'A' + 'a'));
      ++i;
      continue;
    }
    if (c == 0xD0 && i + 1 < collapsed.size()) {
      const unsigned char next = static_cast<unsigned char>(collapsed[i + 1]);
      if (next == 0x81) {
        out.push_back(static_cast<char>(0xD1));
        out.push_back(static_cast<char>(0x91));
        i += 2;
        continue;
      }
      if (next >= 0x90 && next <= 0x9F) {
        out.push_back(static_cast<char>(0xD0));
        out.push_back(static_cast<char>(next + 0x20));
        i += 2;
        continue;
      }
      if (next >= 0xA0 && next <= 0xAF) {
        out.push_back(static_cast<char>(0xD1));
        out.push_back(static_cast<char>(next - 0x20));
        i += 2;
        continue;
      }
    }
    out.push_back(collapsed[i]);
    ++i;
  }
  return out;
}

// Collects unique areas from "areas: A, B" lines of the Assist context snapshot. Never throws and
// never logs snapshot text.
std::vector<ContextArea> ParseContextAreas(const std::string& text) {
  std::vector<ContextArea> areas;
  std::unordered_set<std::string> seen;
  std::size_t pos = 0;
  while (pos <= text.size()) {
    const std::size_t newline = text.find('\n', pos);
    std::string line = text.substr(pos, newline == std::string::npos ? std::string::npos : newline - pos);
    if (!line.empty() && line.back() == '\r') {
      line.pop_back();
    }
    const std::string trimmed = TrimCopy(line);
    if (trimmed.rfind("areas:", 0) == 0) {
      const std::string value = TrimCopy(trimmed.substr(6));
      std::size_t start = 0;
      while (start <= value.size()) {
        const std::size_t comma = value.find(',', start);
        const std::string label = TrimCopy(
          value.substr(start, comma == std::string::npos ? std::string::npos : comma - start)
        );
        if (!label.empty()) {
          const std::string id = NormalizeAreaId(label);
          if (!id.empty() && seen.insert(id).second && areas.size() < 128) {
            ContextArea area;
            area.id = id;
            area.name = label;
            area.stable_id = false;
            areas.push_back(std::move(area));
          }
        }
        if (comma == std::string::npos) {
          break;
        }
        start = comma + 1;
      }
    }
    if (newline == std::string::npos) {
      break;
    }
    pos = newline + 1;
  }
  return areas;
}

// Catalog captured from the MCP handshake and the context snapshot. Guarded by Engine::info_mutex_.
struct McpInfo {
  std::string server_name;
  std::string server_version;
  std::string protocol;
  std::vector<std::string> tools;
  std::vector<std::string> entities;
  std::vector<ContextArea> areas;
  std::size_t resources = 0;
  std::size_t context_bytes = 0;
  bool connected = false;
  bool has_connect_error = false;
  std::string connect_error;
};

// MCP connection proxy: logs only technical data to logcat — method names, tool names,
// tool arguments (device names / areas, never user speech), and compact truncated results.
// Headers (including Authorization: Bearer for Home Assistant) never reach the log: the HTTP connection
// options carry the token, this class only sees JSON-RPC methods/params/results.
class LoggingConnection : public mcp::IConnection {
public:
  struct Hooks {
    std::function<void(const std::string& method, const Json::Value& params, const Json::Value& result)> on_success;
    std::function<void(const std::string& method, const mcp::Error& error)> on_error;
    std::function<void(const std::string& tool, double duration_ms, bool ok, int error_code)> on_tool_call;
  };

  LoggingConnection(mcp::ConnectionPtr inner, Hooks hooks)
    : inner_(std::move(inner))
    , hooks_(std::move(hooks)) {}

  mcp::Result<Json::Value> sendRequest(
    const std::string& method, const Json::Value& params, std::string& out_request_id, uint32_t timeout_ms
  ) override {
    return sendRequestWithGate(method, params, out_request_id, timeout_ms, SendGate{});
  }

  mcp::Result<Json::Value> sendRequestWithGate(
    const std::string& method,
    const Json::Value& params,
    std::string& out_request_id,
    uint32_t timeout_ms,
    const SendGate& gate
  ) override {
    const bool tool_call = method == "tools/call";
    if (tool_call) {
      const std::string tool = params.get("name", "").asString();
      LOGI(
        "MCP tool call: name=%s args=%s",
        tool.c_str(),
        JsonLine(params.get("arguments", Json::Value(Json::objectValue)), 200).c_str()
      );
    }
    const auto call_started = tool_call ? std::chrono::steady_clock::now() : std::chrono::steady_clock::time_point{};
    mcp::Result<Json::Value> result = inner_->sendRequestWithGate(method, params, out_request_id, timeout_ms, gate);
    if (tool_call && hooks_.on_tool_call) {
      const double duration_ms = std::max(
        0.0,
        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - call_started).count()
      );
      hooks_.on_tool_call(
        CompactText(params.get("name", "").asString(), 64),
        duration_ms,
        result.ok(),
        result.ok() ? 0 : static_cast<int>(result.error.code)
      );
    }
    LogResult(method, params, result);
    return result;
  }

  void sendNotification(const std::string& method, const Json::Value& params) override {
    inner_->sendNotification(method, params);
  }

  void setNotificationHandler(NotificationHandler handler) override {
    inner_->setNotificationHandler(std::move(handler));
  }

  void close() override { inner_->close(); }

  bool isConnected() const override { return inner_->isConnected(); }

  void abandonRequest(const std::string& request_id) override { inner_->abandonRequest(request_id); }

  void setCloseHandler(CloseHandler handler) override { inner_->setCloseHandler(std::move(handler)); }

private:
  void LogResult(const std::string& method, const Json::Value& params, const mcp::Result<Json::Value>& result) {
    if (!result.ok()) {
      LOGE(
        "MCP %s failed: code=%d message=%s",
        method.c_str(),
        static_cast<int>(result.error.code),
        CompactText(result.error.message, 160).c_str()
      );
      if (hooks_.on_error) {
        hooks_.on_error(method, result.error);
      }
      return;
    }
    const Json::Value& value = result.value;
    if (method == "initialize") {
      LOGI(
        "MCP initialize ok: server=%s version=%s protocol=%s",
        value["serverInfo"].get("name", "?").asString().c_str(),
        value["serverInfo"].get("version", "?").asString().c_str(),
        value.get("protocolVersion", "?").asString().c_str()
      );
    } else if (method == "tools/list") {
      const Json::Value& tools = value["tools"];
      if (tools.isArray()) {
        std::string names;
        for (const auto& tool : tools) {
          if (!names.empty()) {
            names += ",";
          }
          names += tool.get("name", "?").asString();
        }
        LOGI(
          "MCP tools/list ok: count=%u names=%s",
          static_cast<unsigned>(tools.size()),
          CompactText(names, 512).c_str()
        );
      } else {
        LOGI("MCP tools/list ok: unexpected payload");
      }
    } else if (method == "tools/call") {
      const std::string tool = params.get("name", "").asString();
      std::string text;
      const Json::Value& content = value["content"];
      if (content.isArray()) {
        for (const auto& item : content) {
          if (item.get("type", "").asString() == "text") {
            text += item.get("text", "").asString();
          }
        }
      }
      LOGI(
        "MCP tool result: name=%s isError=%d text=%s",
        tool.c_str(),
        value.get("isError", false).asBool() ? 1 : 0,
        CompactText(text, 300).c_str()
      );
    } else if (method == "resources/list") {
      const Json::Value& resources = value["resources"];
      LOGI(
        "MCP resources/list ok: count=%u",
        resources.isArray() ? static_cast<unsigned>(resources.size()) : 0U
      );
    } else if (method == "resources/read") {
      const Json::Value& contents = value["contents"];
      std::size_t bytes = 0;
      if (contents.isArray() && !contents.empty()) {
        bytes = contents[0].get("text", "").asString().size();
      }
      LOGI("MCP resource read: uri=%s bytes=%zu", params.get("uri", "").asString().c_str(), bytes);
    } else if (method != "ping") {
      LOGI("MCP %s ok", method.c_str());
    }
    if (hooks_.on_success) {
      hooks_.on_success(method, params, value);
    }
  }

  mcp::ConnectionPtr inner_;
  Hooks hooks_;
};

std::string SessionOutcome(const AssistantSessionEvent& event, bool tool_error) {
  if (event.listen_again) {
    return "CLARIFICATION";
  }
  const bool no_reply = event.text.empty() &&
    (event.reason == "reset" || event.reason == "dropped" ||
     event.reason == "cancelled" || event.reason == "no query");
  if (no_reply) {
    return {};
  }
  if (tool_error) {
    return "ERROR";
  }
  if (event.source == AssistantSessionEvent::Source::FALLBACK_TEXT ||
      event.source == AssistantSessionEvent::Source::FALLBACK_RULES) {
    return "ERROR";
  }
  if (!event.reason.empty()) {
    return "ERROR";
  }
  if (event.source == AssistantSessionEvent::Source::ASSISTANT ||
      event.source == AssistantSessionEvent::Source::RULES) {
    return "SUCCESS";
  }
  return "UNKNOWN";
}

class Engine {
public:
  Engine() = default;
  Engine(const Engine&) = delete;
  Engine& operator=(const Engine&) = delete;

  ~Engine() { Destroy(); }

  // Loads the model and subscribes to the graph outputs. Throws std::exception on a setup error.
  // Modes: ha_url non-empty -> Stage 10 Home Assistant MCP (Bearer token required);
  //        test_mcp_url non-empty -> Stage 9 test MCP (no token);
  //        both empty -> Stage 7/8 local no-tools dialogue (no network).
  // reply_output_mode: VOICE keeps the tts part/feature; BEEP and SILENT skip tts,
  //        so the core default tts_stub supplies reply_played/speech_synthesized without TTS inference.
  void Create(
    const std::string& model_dir,
    const std::string& test_mcp_url,
    const std::string& ha_url,
    const std::string& ha_token,
    const std::string& ca_info_path,
    const std::string& reply_output_mode
  ) {
    EnsureNodesRegistered();
    if (!reply_output_mode.empty() && reply_output_mode != "VOICE" &&
        reply_output_mode != "BEEP" && reply_output_mode != "SILENT") {
      throw std::runtime_error("unknown reply output mode: " + reply_output_mode);
    }
    const bool tts_mode = reply_output_mode.empty() || reply_output_mode == "VOICE";

    if (!ha_url.empty() && !test_mcp_url.empty()) {
      throw std::runtime_error("Test MCP and Home Assistant cannot be enabled at the same time");
    }
    McpMode mode = McpMode::LOCAL;
    if (!ha_url.empty()) {
      mode = McpMode::HOME_ASSISTANT;
      if (!(ha_url.rfind("http://", 0) == 0 || ha_url.rfind("https://", 0) == 0)) {
        throw std::runtime_error("Home Assistant MCP URL must start with http:// or https://");
      }
      if (ha_token.empty()) {
        throw std::runtime_error("Home Assistant access token is not set");
      }
    } else if (!test_mcp_url.empty()) {
      mode = McpMode::TEST_MCP;
      if (!(test_mcp_url.rfind("http://", 0) == 0 || test_mcp_url.rfind("https://", 0) == 0)) {
        throw std::runtime_error("Test MCP URL must start with http:// or https://");
      }
    }
    mode_ = mode;
    endpoint_safe_ = mode == McpMode::HOME_ASSISTANT ? SafeEndpoint(ha_url)
                    : mode == McpMode::TEST_MCP     ? SafeEndpoint(test_mcp_url)
                                                    : "";
    const bool mcp_enabled = mode != McpMode::LOCAL;
    const std::string& mcp_url = mode == McpMode::HOME_ASSISTANT ? ha_url : test_mcp_url;

    const std::filesystem::path root(model_dir);
    if (!std::filesystem::is_directory(root)) {
      throw std::runtime_error("model directory is not accessible: " + root.string());
    }

    const auto core_dir = root / "core";
    if (!std::filesystem::is_directory(core_dir)) {
      throw std::runtime_error("core part is missing in the model directory");
    }

    RuntimePart core;
    core.id = "core";
    core.data = ModelFileData{Utf8Path(core_dir)};
    std::string core_config;
    if (mcp_enabled) {
      // Stage 9: the demo core config with the `mcp` model environment (mcp / mcp_http modules).
      core_config = "config.yaml";
      if (!std::filesystem::exists(core_dir / core_config)) {
        throw std::runtime_error(
          std::string(mode == McpMode::HOME_ASSISTANT ? "Home Assistant MCP" : "Test MCP") +
          " requires core/config.yaml in the model directory"
        );
      }
    } else {
      // Stage 6 core config is the demo config without the unused MCP environment block.
      core_config = "config.stage6.yaml";
      if (!std::filesystem::exists(core_dir / core_config)) {
        LOGI("config.stage6.yaml is missing, falling back to config.yaml");
        core_config = "config.yaml";
      }
    }
    core.versions.emplace("core", SubmodelVersion{core_config});

    std::vector<RuntimePart> parts;
    const char* const part_ids[] = {"spotter", "offline_assistant", "asr", "eou", "tts", "function_calling"};
    bool has_tts = false;
    bool has_function_calling = false;
    for (const char* part_id : part_ids) {
      const std::string part_name(part_id);
      if (part_name == "tts" && !tts_mode) {
        LOGI("part tts skipped (reply output mode %s)", reply_output_mode.c_str());
        continue;
      }
      const auto part_dir = root / part_id;
      if (!std::filesystem::is_directory(part_dir)) {
        if (part_name == "function_calling") {
          throw std::runtime_error(
            "function_calling part is missing in the model directory: push GigaEdge-LLM function_calling/* "
            "(ai-sage/GigaEdge-LLM) to files/model/function_calling"
          );
        }
        LOGI("part %s is missing and is skipped", part_id);
        continue;
      }
      if (part_name == "tts") {
        has_tts = true;
      }
      RuntimePart part = ReadPartMeta(part_dir, part_id);
      if (std::string(part_id) == "function_calling") {
        if (mcp_enabled) {
          // Stage 9/10 MCP: the upstream Home Assistant function-calling graph (ha_* nodes + MCP tools).
          // The part's meta.json already names config.yaml; it is set explicitly so the mode is unambiguous.
          const auto ha_config = part_dir / "model" / "config.yaml";
          if (!std::filesystem::exists(ha_config)) {
            throw std::runtime_error(
              std::string(mode == McpMode::HOME_ASSISTANT ? "Home Assistant MCP" : "Test MCP") +
              " requires function_calling/model/config.yaml in the model directory"
            );
          }
          std::string function_calling_config = "config.yaml";
          if (std::filesystem::exists(part_dir / "model" / kMcpRoomConfigName)) {
            function_calling_config = kMcpRoomConfigName;
          }
          part.versions["function_calling"] = SubmodelVersion{function_calling_config};
          has_function_calling = true;
          LOGI(
            "part function_calling registered (%s, %s)",
            mode == McpMode::HOME_ASSISTANT ? "Stage 10 Home Assistant MCP" : "Stage 9 Test MCP",
            function_calling_config.c_str()
          );
        } else {
          // Stage 7 local no-tools dialogue override. The upstream config.yaml of the part is the Home Assistant /
          // MCP function-calling graph and is not loaded without an explicit test MCP endpoint.
          const auto override_config = part_dir / "model" / "config.local_dialogue.yaml";
          if (!std::filesystem::exists(override_config)) {
            throw std::runtime_error(
              "function_calling override config is missing: function_calling/model/config.local_dialogue.yaml"
            );
          }
          std::string local_config = "config.local_dialogue.yaml";
          if (std::filesystem::exists(part_dir / "model" / kLocalStyleConfigName)) {
            local_config = kLocalStyleConfigName;
          }
          part.versions["function_calling"] = SubmodelVersion{local_config};
          has_function_calling = true;
          LOGI(
            "part function_calling registered (Stage 7 local dialogue, %s)",
            local_config.c_str()
          );
        }
      } else if (part_name == "offline_assistant") {
        std::string continuation_config = "config.yaml";
        if (std::filesystem::exists(part_dir / "model" / kContinuationConfigName)) {
          continuation_config = kContinuationConfigName;
        }
        part.versions["offline_assistant"] = SubmodelVersion{continuation_config};
        LOGI("part offline_assistant registered (%s)", continuation_config.c_str());
      } else if (part_name == "spotter") {
        std::string spotter_config = "config.yaml";
        if (std::filesystem::exists(part_dir / "model" / kSpotterConfigName)) {
          spotter_config = kSpotterConfigName;
        }
        bool updated = false;
        for (auto& [version_id, version] : part.versions) {
          if (version_id.find("spotter") != std::string::npos) {
            version = SubmodelVersion{spotter_config};
            updated = true;
          }
        }
        if (!updated) {
          throw std::runtime_error("spotter meta.json has no spotter version");
        }
        LOGI("part spotter registered (%s)", spotter_config.c_str());
      } else {
        LOGI("part %s registered", part_id);
      }
      parts.push_back(std::move(part));
    }

    std::unordered_set<std::string> features = {"offline_assistant"};
    if (has_tts) {
      features.insert("tts");
    }

    manager_ = std::make_unique<RuntimeManager>(core, parts, EnvironmentsMap{}, features);
    const UpdateAction action = manager_->InitialUpdateState();
    for (const auto& version : action.inactive_versions) {
      LOGI("version is inactive: %s", version.c_str());
      if (version == "asr" || version == "eou" || version == "tts" || version == "function_calling") {
        throw std::runtime_error("required model version failed to load: " + version);
      }
    }

    runtime_ = manager_->Model();
    if (!runtime_) {
      throw std::runtime_error("runtime was not created");
    }

    const std::unordered_set<std::string> fed = {
      "audio", "debug_text", "manual_activation", "cancel_session", "dialogue_reset"};
    const auto& inputs = runtime_->InputNames();
    if (std::unordered_set<std::string>(inputs.begin(), inputs.end()) != fed) {
      throw std::runtime_error("core inputs do not match the Stage 6 tick contract");
    }

    runtime_->Subscribe<std::string>(
      {}, "user_query_text", [this](const std::string& text, const std::any&) {
        if (!text.empty()) {
          const int64_t now = SteadyNowMs();
          if (asr_pending_.exchange(false)) {
            const int64_t started = session_started_at_ms_.load();
            if (started > 0 && now >= started) {
              PushDiagnosticLatency("asr_ms", static_cast<double>(now - started));
            }
          }
          if (!query_pending_.exchange(true)) {
            query_delivered_at_ms_.store(now);
          }
          PushEvent("query", text);
        }
      }
    );
    runtime_->Subscribe<AssistantSessionEvents>(
      {}, "assistant_session", [this](const AssistantSessionEvents& events, const std::any&) {
        for (const auto& event : events) {
          const int64_t now = SteadyNowMs();
          if (event.kind == AssistantSessionEvent::Kind::STARTED) {
            tool_error_in_turn_.store(false);
            session_started_at_ms_.store(now);
            asr_pending_.store(true);
            query_pending_.store(false);
            query_delivered_at_ms_.store(0);
            reply_pushed_at_ms_.store(0);
            tts_prepare_pending_.store(false);
            if (!event.manual) {
              // Runtime не отдаёт timestamp инференса spotter, поэтому это честная доставка
              // события активации от spotter до session STARTED, а не чистое время детектора.
              const int64_t activation = spotter_last_activation_at_ms_.load();
              if (activation > 0 && now >= activation && now - activation <= 5000) {
                PushDiagnosticLatency("wake_word_event_delivery_ms", static_cast<double>(now - activation));
              }
            }
            LOGI("session started: activation=%s", event.manual ? "manual" : "word");
            PushEvent("wake", event.manual ? "manual" : "word");
          } else {
            asr_pending_.store(false);
            const int64_t query_at = query_delivered_at_ms_.exchange(0);
            const bool query_pending = query_pending_.exchange(false);
            const bool meaningful_reply = !event.text.empty() || event.listen_again;
            if (query_pending && meaningful_reply && query_at > 0 && now >= query_at) {
              PushDiagnosticLatency("reply_total_ms", static_cast<double>(now - query_at));
            }
            if (meaningful_reply) {
              reply_pushed_at_ms_.store(now);
              tts_prepare_pending_.store(true);
            }
            // Reply text stays in the UI; the log records only its origin and size.
            LOGI(
              "session reply: source=%s reason='%s' text_bytes=%zu listen_again=%d",
              SessionSourceName(event.source),
              event.reason.c_str(),
              event.text.size(),
              event.listen_again ? 1 : 0
            );
            PushEvent("reply", event.text);
            const std::string outcome = SessionOutcome(event, tool_error_in_turn_.load());
            if (!outcome.empty()) {
              LOGI("session outcome: %s", outcome.c_str());
              PushEvent("outcome", outcome);
            }
          }
        }
      }
    );

    // Structured LLM timing from the assistant result trace (finished turns only; no user text).
    if (runtime_->HasOutput({}, "assistant_result")) {
      try {
        runtime_->Subscribe<AssistantResult>(
          {}, "assistant_result", [this](const AssistantResult& result, const std::any&) {
            if (!result.trace.finished || result.trace.request_id.empty()) {
              return;
            }
            {
              std::lock_guard<std::mutex> lock(diag_state_mutex_);
              if (last_llm_trace_request_id_ == result.trace.request_id) {
                return;
              }
              last_llm_trace_request_id_ = result.trace.request_id;
            }
            Json::Value meta(Json::objectValue);
            meta["ok"] = result.status == AssistantStatus::OK;
            PushDiagnosticLatency("llm_total_ms", std::max(0.0, result.trace.ms), meta);
          }
        );
        LOGI("diagnostics subscribed to assistant_result");
      } catch (const std::exception& error) {
        LOGI("diagnostics subscribe assistant_result failed: %s", error.what());
      }
    }
    if (has_tts) {
      runtime_->Subscribe<SynthesizedAudio>(
        {}, "tts_audio", [this](const SynthesizedAudio& audio, const std::any&) {
          if (audio.samples.empty()) {
            return;
          }
          if (tts_prepare_pending_.exchange(false)) {
            const int64_t now = SteadyNowMs();
            const int64_t reply_at = reply_pushed_at_ms_.load();
            if (reply_at > 0 && now >= reply_at && now - reply_at <= 30000) {
              PushDiagnosticLatency("tts_prepare_ms", static_cast<double>(now - reply_at));
            }
          }
          TtsChunk chunk;
          chunk.sample_rate = audio.sample_rate;
          chunk.pcm.reserve(audio.samples.size());
          for (const float sample : audio.samples) {
            const float clamped = std::clamp(sample, -1.0F, 1.0F);
            chunk.pcm.push_back(static_cast<int16_t>(clamped * 32767.0F));
          }
          PushTts(std::move(chunk));
        }
      );
    }

    // Diagnostic subscription for the real spotter score (never stores audio, never logs scores).
    if (runtime_->HasOutput({}, "events_spotter")) {
      try {
        runtime_->Subscribe<std::vector<SpotterEvent>>(
          {}, "events_spotter", [this](const std::vector<SpotterEvent>& events, const std::any&) {
            float best = -1.0F;
            int best_type = static_cast<int>(SpotterEventType::NONE);
            bool found = false;
            bool activation = false;
            for (const auto& batch : events) {
              for (const auto& event : batch) {
                if (event.hot_word != "wake" && event.hotword_id != "wake") {
                  continue;
                }
                if (event.event_type == SpotterEventType::ACTIVATION) {
                  activation = true;
                }
                if (!found || event.score > best) {
                  best = event.score;
                  best_type = static_cast<int>(event.event_type);
                  found = true;
                }
              }
            }
            if (found) {
              const int64_t now_ms = SteadyNowMs();
              spotter_last_score_.store(best);
              spotter_last_event_type_.store(best_type);
              spotter_last_at_ms_.store(now_ms);
              spotter_has_value_.store(true);
              if (activation) {
                spotter_last_activation_at_ms_.store(now_ms);
              }
            }
          }
        );
        spotter_diagnostics_available_.store(true);
        LOGI("wake diagnostics subscribed to events_spotter");
      } catch (const std::exception& error) {
        LOGI("wake diagnostics subscribe failed: %s", error.what());
      }
    } else {
      LOGI("wake diagnostics unavailable: events_spotter output not found");
    }

    if (mcp_enabled) {
      ConnectMcp(mode, mcp_url, ha_token, ca_info_path);
    }

    const char* mode_text = mode == McpMode::HOME_ASSISTANT
      ? "Stage 10 Home Assistant MCP connected, token used, tools enabled"
      : mode == McpMode::TEST_MCP
        ? "Stage 9 test MCP connected, tools enabled, no Home Assistant"
        : "local dialogue, no MCP, no tools";
    LOGI(
      "model is ready: parts registered, tts=%d, function_calling=%d (%s)",
      has_tts ? 1 : 0,
      has_function_calling ? 1 : 0,
      mode_text
    );
  }

  // Connects the MCP capability to the explicitly configured endpoint over Streamable HTTP.
  //   * TEST_MCP: no Authorization header (virtual_house takes any/no token);
  //   * HOME_ASSISTANT: `Authorization: Bearer <Long-Lived Access Token>` + CA bundle path for HTTPS.
  // The token is passed only into HttpConnectionOptions::headers and is never logged.
  void ConnectMcp(McpMode mode, const std::string& url, const std::string& token, const std::string& ca_info_path) {
    const auto connect_started = std::chrono::steady_clock::now();
    const bool is_ha = mode == McpMode::HOME_ASSISTANT;
    const std::string mode_name = is_ha ? "ha" : "test_mcp";
    const auto connect_ms = [&connect_started]() {
      return std::max(
        0.0,
        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - connect_started).count()
      );
    };
    const auto emit_connect_error = [this, &mode_name](bool timeout) {
      Json::Value meta(Json::objectValue);
      meta["mode"] = mode_name;
      meta["timeout"] = timeout;
      PushDiagnosticError("mcp_connect_failed", meta);
    };
    const std::string server_id = is_ha ? kHomeAssistantServerId : kTestMcpServerId;
    mcp_capability_ = mcp::CreateMcpCapability(*manager_);
    manager_->RegisterCapability<mcp::IMCPCapability>(mcp_capability_);

    web_transport_curl::CurlWebTransportOptions transport_options;
    transport_options.timeout_ms = is_ha ? 15000 : 12000;
    transport_options.connect_timeout_ms = is_ha ? 6000 : 4000;
    transport_options.bypass_proxy = true;
    if (!ca_info_path.empty()) {
      transport_options.ca_info = ca_info_path;
    }
    mcp_transport_ = web_transport_curl::CreateCurlWebTransport(url, transport_options);
    if (!mcp_transport_) {
      emit_connect_error(false);
      throw std::runtime_error("web_transport_curl module is not built in this runtime");
    }

    mcp_http::HttpConnectionOptions options;
    if (is_ha) {
      options.headers.emplace_back("Authorization", "Bearer " + token);
    }
    auto http = mcp_http::CreateHttpConnection(mcp_transport_, std::move(options));
    if (!http) {
      emit_connect_error(false);
      throw std::runtime_error("mcp_http module is not built in this runtime");
    }
    LoggingConnection::Hooks hooks;
    hooks.on_success = [this](const std::string& method, const Json::Value& params, const Json::Value& result) {
      OnMcpSuccess(method, params, result);
    };
    hooks.on_error = [this](const std::string& method, const mcp::Error& error) { OnMcpError(method, error); };
    hooks.on_tool_call = [this](
      const std::string& tool, double duration_ms, bool ok, int error_code
    ) {
      Json::Value meta(Json::objectValue);
      meta["tool"] = tool;
      meta["ok"] = ok;
      if (!ok) {
        meta["error_code"] = error_code;
      }
      PushDiagnosticLatency("mcp_call_ms", std::max(0.0, duration_ms), meta);
      if (!ok) {
        Json::Value error_meta(Json::objectValue);
        error_meta["tool"] = tool;
        error_meta["error_code"] = error_code;
        PushDiagnosticError("mcp_call_error_" + std::to_string(error_code), error_meta);
      }
    };
    mcp_connection_ = std::make_shared<LoggingConnection>(std::move(http), std::move(hooks));
    mcp_capability_->OnConnectionAdded(server_id, mcp_connection_);
    mcp_server_added_ = true;
    mcp_server_id_ = server_id;

    const auto timeout = is_ha ? kHaConnectTimeoutMs : kMcpConnectTimeoutMs;
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeout);
    while (true) {
      const auto ids = mcp_capability_->GetServerIds();
      if (std::find(ids.begin(), ids.end(), server_id) != ids.end()) {
        break;
      }
      std::string connect_error;
      {
        std::lock_guard<std::mutex> lock(info_mutex_);
        if (info_.has_connect_error) {
          connect_error = info_.connect_error;
        }
      }
      if (!connect_error.empty()) {
        emit_connect_error(false);
        if (is_ha) {
          throw std::runtime_error(
            "Home Assistant MCP connection failed: " + connect_error + " (endpoint " + SafeEndpoint(url) +
            "; check URL, internet/Wi-Fi and access token)"
          );
        }
        throw std::runtime_error(
          "Test MCP connection failed: " + connect_error + " (endpoint " + SafeEndpoint(url) + ")"
        );
      }
      if (std::chrono::steady_clock::now() >= deadline) {
        emit_connect_error(true);
        if (is_ha) {
          throw std::runtime_error(
            "Home Assistant MCP server did not answer (check URL, internet/Wi-Fi and access token): " +
            SafeEndpoint(url)
          );
        }
        throw std::runtime_error(
          "Test MCP server did not answer (check Wi-Fi LAN, LAN IP and Windows firewall TCP 8124): " +
          SafeEndpoint(url)
        );
      }
      std::this_thread::sleep_for(std::chrono::milliseconds(20));
    }
    {
      std::lock_guard<std::mutex> lock(info_mutex_);
      info_.connected = true;
    }
    {
      Json::Value meta(Json::objectValue);
      meta["mode"] = mode_name;
      meta["ok"] = true;
      PushDiagnosticLatency("mcp_connect_ms", connect_ms(), meta);
    }
    LOGI(
      "%s connected: server=%s endpoint=%s%s",
      is_ha ? "Home Assistant MCP" : "Test MCP",
      server_id.c_str(),
      SafeEndpoint(url).c_str(),
      is_ha ? " (token used, not logged)" : " (no token, test endpoint only)"
    );
  }

  void OnMcpSuccess(const std::string& method, const Json::Value& params, const Json::Value& value) {
    std::lock_guard<std::mutex> lock(info_mutex_);
    if (method == "tools/call" && value.get("isError", false).asBool()) {
      tool_error_in_turn_.store(true);
    }
    if (method == "initialize") {
      info_.server_name = value["serverInfo"].get("name", "?").asString();
      info_.server_version = value["serverInfo"].get("version", "?").asString();
      info_.protocol = value.get("protocolVersion", "?").asString();
    } else if (method == "tools/list") {
      info_.tools.clear();
      const Json::Value& tools = value["tools"];
      if (tools.isArray()) {
        for (const auto& tool : tools) {
          const std::string name = tool.get("name", "").asString();
          if (!name.empty() && info_.tools.size() < 200) {
            info_.tools.push_back(name);
          }
        }
      }
    } else if (method == "resources/list") {
      const Json::Value& resources = value["resources"];
      info_.resources = resources.isArray() ? resources.size() : 0U;
    } else if (method == "resources/read") {
      const Json::Value& contents = value["contents"];
      if (contents.isArray() && !contents.empty()) {
        const std::string text = contents[0].get("text", "").asString();
        info_.context_bytes += text.size();
        auto entities = ParseContextEntities(text);
        if (!entities.empty()) {
          info_.entities = std::move(entities);
        }
        const std::string uri = params.get("uri", "").asString();
        if (uri.empty() || uri.find("context-snapshot") != std::string::npos) {
          info_.areas = ParseContextAreas(text);
        }
      }
    }
  }

  void OnMcpError(const std::string& method, const mcp::Error& error) {
    // A transport/protocol error of tools/call is a structured tool failure for the current turn.
    if (method == "tools/call") {
      tool_error_in_turn_.store(true);
      return;
    }
    // Only the handshake steps that make the server unusable are connection errors. A failed
    // resources/list, resources/templates/list or resources/read is non-fatal for the MCP service
    // (templates in particular may be unsupported by the server).
    if (method != "initialize" && method != "tools/list") {
      return;
    }
    std::lock_guard<std::mutex> lock(info_mutex_);
    info_.has_connect_error = true;
    info_.connect_error = CompactText(
      method + " failed: code=" + std::to_string(static_cast<int>(error.code)) + " " + error.message, 240
    );
  }

  // Live score of the real spotter detector for the optional diagnostics UI (JSON; no audio/token).
  std::string WakeDiagnosticsJson() const {
    Json::Value root(Json::objectValue);
    root["available"] = spotter_diagnostics_available_.load();
    root["has_value"] = spotter_has_value_.load();
    if (spotter_has_value_.load()) {
      root["score"] = spotter_last_score_.load();
      root["event"] = SpotterEventTypeName(spotter_last_event_type_.load());
      const int64_t age = std::max<int64_t>(0, SteadyNowMs() - spotter_last_at_ms_.load());
      root["age_ms"] = static_cast<Json::Int64>(age);
    }
    Json::StreamWriterBuilder builder;
    builder["indentation"] = "";
    return Json::writeString(builder, root);
  }

  // Technical integration summary for the Home Assistant settings screen (JSON, never contains the token).
  std::string IntegrationInfoJson() const {
    std::lock_guard<std::mutex> lock(info_mutex_);
    Json::Value root(Json::objectValue);
    root["mode"] = mode_ == McpMode::HOME_ASSISTANT ? "ha" : mode_ == McpMode::TEST_MCP ? "test_mcp" : "local";
    root["endpoint"] = endpoint_safe_;
    root["connected"] = info_.connected;
    root["server"] = info_.server_name;
    root["version"] = info_.server_version;
    root["protocol"] = info_.protocol;
    Json::Value tools(Json::arrayValue);
    for (const auto& tool : info_.tools) {
      tools.append(tool);
    }
    root["tools"] = std::move(tools);
    Json::Value entities(Json::arrayValue);
    for (const auto& entity : info_.entities) {
      entities.append(entity);
    }
    root["entities"] = std::move(entities);
    Json::Value areas(Json::arrayValue);
    for (const auto& area : info_.areas) {
      Json::Value item(Json::objectValue);
      item["id"] = area.id;
      item["name"] = area.name;
      item["stable_id"] = area.stable_id;
      areas.append(std::move(item));
    }
    root["areas"] = std::move(areas);
    root["resources"] = static_cast<Json::UInt>(info_.resources);
    root["context_bytes"] = static_cast<Json::UInt64>(info_.context_bytes);
    root["error"] = info_.connect_error;
    Json::StreamWriterBuilder builder;
    builder["indentation"] = "";
    return Json::writeString(builder, root);
  }

  void RequestManualActivation() {
    manual_activation_requested_.store(true);
  }

  void RequestCancelSession() {
    cancel_session_requested_.store(true);
  }

  void Start() {
    running_.store(true);
    LOGI("engine started");
  }

  void Stop() {
    running_.store(false);
    manual_activation_requested_.store(false);
    cancel_session_requested_.store(false);
    {
      std::lock_guard<std::mutex> lock(queue_mutex_);
      tts_.clear();
    }
    queue_cv_.notify_all();
    LOGI("engine stopped");
  }

  // Releases the graph before the Engine object is deleted. Runtime callbacks hold `this`,
  // so the runtime and the manager are destroyed first. The MCP connection goes first (same order
  // as the offline_assistant demo): close the connection, remove the server, shut the transport down.
  void Destroy() {
    Stop();
    if (mcp_connection_) {
      mcp_connection_->close();
    }
    if (mcp_server_added_ && mcp_capability_) {
      mcp_capability_->OnConnectionRemoved(mcp_server_id_.empty() ? kTestMcpServerId : mcp_server_id_);
      mcp_server_added_ = false;
    }
    if (mcp_transport_) {
      mcp_transport_->Shutdown();
      mcp_transport_.reset();
    }
    mcp_connection_.reset();
    mcp_capability_.reset();
    runtime_.reset();
    manager_.reset();
    {
      std::lock_guard<std::mutex> lock(queue_mutex_);
      events_.clear();
      tts_.clear();
    }
  }

  void PushAudio(const int16_t* data, std::size_t size) {
    if (!running_.load()) {
      return;
    }
    if (data == nullptr || size == 0) {
      return;
    }

    // One tick must contain one 50 ms chunk. Excess samples are dropped, short chunks are zero-filled.
    std::vector<float> samples(kChunkSamples, 0.0F);
    const std::size_t count = std::min<std::size_t>(size, kChunkSamples);
    for (std::size_t i = 0; i < count; ++i) {
      samples[i] = static_cast<float>(data[i]) / 32768.0F;
    }

    std::lock_guard<std::mutex> lock(push_mutex_);
    if (!running_.load() || !runtime_) {
      return;
    }
    const int32_t chunk_id = ++chunk_id_;
    const bool manual_activation = manual_activation_requested_.exchange(false);
    const bool cancel_session = cancel_session_requested_.exchange(false);
    try {
      runtime_->Push<std::vector<float>>({}, "audio", std::move(samples), chunk_id);
      runtime_->Push<std::string>({}, "debug_text", std::string{}, chunk_id);
      runtime_->Push<bool>({}, "manual_activation", manual_activation, chunk_id);
      runtime_->Push<bool>({}, "cancel_session", cancel_session, chunk_id);
      runtime_->Push<bool>({}, "dialogue_reset", false, chunk_id);
    } catch (const std::exception& error) {
      running_.store(false);
      LOGE("tick failed: %s", error.what());
      PushDiagnosticError("runtime_tick_failed");
      PushEvent("error", error.what());
    }
  }

  bool PollEvent(UiEvent* event) {
    std::lock_guard<std::mutex> lock(queue_mutex_);
    if (events_.empty()) {
      return false;
    }
    *event = std::move(events_.front());
    events_.pop_front();
    return true;
  }

  bool PollTts(std::vector<int16_t>* pcm, int* sample_rate, int timeout_ms) {
    std::unique_lock<std::mutex> lock(queue_mutex_);
    if (tts_.empty() && timeout_ms > 0) {
      queue_cv_.wait_for(lock, std::chrono::milliseconds(timeout_ms), [this] {
        return !tts_.empty() || !running_.load();
      });
    }
    if (tts_.empty()) {
      return false;
    }
    *pcm = std::move(tts_.front().pcm);
    *sample_rate = tts_.front().sample_rate;
    tts_.pop_front();
    return true;
  }

  int LastTtsSampleRate() const { return last_tts_sample_rate_.load(); }

private:
  std::string DiagnosticJson(
    const char* type, const std::string& name, double value_ms, const Json::Value& meta
  ) const {
    Json::Value root(Json::objectValue);
    root["type"] = type;
    root["name"] = name;
    if (std::string(type) == "latency") {
      root["value"] = std::max(0.0, value_ms);
      root["unit"] = "ms";
    }
    root["ts_ms"] = static_cast<Json::Int64>(SteadyNowMs());
    if (meta.isObject()) {
      root["meta"] = meta;
    }
    Json::StreamWriterBuilder builder;
    builder["indentation"] = "";
    builder["precision"] = 6;
    return Json::writeString(builder, root);
  }

  void PushDiagnosticLatency(
    const std::string& name, double value_ms, const Json::Value& meta = Json::Value(Json::nullValue)
  ) {
    PushEvent("diag", DiagnosticJson("latency", name, value_ms, meta));
  }

  void PushDiagnosticError(const std::string& code, const Json::Value& meta = Json::Value(Json::nullValue)) {
    PushEvent("diag", DiagnosticJson("error", code, 0.0, meta));
  }

  void PushEvent(const std::string& kind, const std::string& text) {
    std::lock_guard<std::mutex> lock(queue_mutex_);
    if (events_.size() >= kMaxQueuedEvents) {
      events_.pop_front();
    }
    events_.push_back(UiEvent{kind, text});
  }

  void PushTts(TtsChunk chunk) {
    if (chunk.sample_rate > 0) {
      last_tts_sample_rate_.store(chunk.sample_rate);
    }
    {
      std::lock_guard<std::mutex> lock(queue_mutex_);
      tts_.push_back(std::move(chunk));
    }
    queue_cv_.notify_one();
  }

  std::unique_ptr<RuntimeManager> manager_;
  std::shared_ptr<Runtime> runtime_;
  std::shared_ptr<mcp::IMCPCapability> mcp_capability_;
  mcp::ConnectionPtr mcp_connection_;
  std::shared_ptr<web_transport_curl::CurlWebTransport> mcp_transport_;
  bool mcp_server_added_ = false;
  std::string mcp_server_id_;
  McpMode mode_ = McpMode::LOCAL;
  std::string endpoint_safe_;
  mutable std::mutex info_mutex_;
  McpInfo info_;

  std::atomic<bool> running_{false};
  std::atomic<int> last_tts_sample_rate_{24000};
  std::atomic<bool> tool_error_in_turn_{false};
  std::atomic<bool> manual_activation_requested_{false};
  std::atomic<bool> cancel_session_requested_{false};
  std::atomic<bool> spotter_diagnostics_available_{false};
  std::atomic<bool> spotter_has_value_{false};
  std::atomic<float> spotter_last_score_{-1.0F};
  std::atomic<int> spotter_last_event_type_{0};
  std::atomic<int64_t> spotter_last_at_ms_{0};
  std::atomic<int64_t> spotter_last_activation_at_ms_{0};

  // Typed latency timestamps in the native steady_clock domain (never compared with Kotlin uptime).
  std::atomic<int64_t> session_started_at_ms_{0};
  std::atomic<bool> asr_pending_{false};
  std::atomic<bool> query_pending_{false};
  std::atomic<int64_t> query_delivered_at_ms_{0};
  std::atomic<int64_t> reply_pushed_at_ms_{0};
  std::atomic<bool> tts_prepare_pending_{false};
  std::mutex diag_state_mutex_;
  std::string last_llm_trace_request_id_;

  std::mutex push_mutex_;
  int32_t chunk_id_ = 0;

  std::mutex queue_mutex_;
  std::condition_variable queue_cv_;
  std::deque<UiEvent> events_;
  std::deque<TtsChunk> tts_;
};

Engine* FromHandle(jlong handle) {
  return reinterpret_cast<Engine*>(static_cast<intptr_t>(handle));
}

const char* SessionSourceName(AssistantSessionEvent::Source source) {
  switch (source) {
    case AssistantSessionEvent::Source::NONE:
      return "NONE";
    case AssistantSessionEvent::Source::RULES:
      return "RULES";
    case AssistantSessionEvent::Source::ASSISTANT:
      return "ASSISTANT";
    case AssistantSessionEvent::Source::FALLBACK_RULES:
      return "FALLBACK_RULES";
    case AssistantSessionEvent::Source::FALLBACK_TEXT:
      return "FALLBACK_TEXT";
  }
  return "UNKNOWN";
}

void ThrowJava(JNIEnv* env, const std::string& message) {
  if (env->ExceptionCheck()) {
    return;
  }
  jclass exception = env->FindClass("java/lang/IllegalStateException");
  if (exception != nullptr) {
    env->ThrowNew(exception, message.c_str());
  }
}

std::string JStringToUtf8(JNIEnv* env, jstring value) {
  if (value == nullptr) {
    return {};
  }
  const char* chars = env->GetStringUTFChars(value, nullptr);
  if (chars == nullptr) {
    return {};
  }
  std::string out(chars);
  env->ReleaseStringUTFChars(value, chars);
  return out;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_gigaedge_android_NativeEngine_nativeCreate(
  JNIEnv* env,
  jobject /*thiz*/,
  jstring model_dir,
  jstring test_mcp_url,
  jstring ha_url,
  jstring ha_token,
  jstring ca_info_path,
  jstring reply_output_mode
) {
  if (model_dir == nullptr) {
    SetLastError("model directory is not set");
    return 0;
  }
  const std::string path = JStringToUtf8(env, model_dir);
  if (path.empty()) {
    SetLastError("model directory cannot be read");
    return 0;
  }

  // Empty URLs mean the local no-tools dialogue (no MCP, no network); test_mcp_url and ha_url are
  // mutually exclusive; ha_token is passed only into the Authorization header and never logged.
  const std::string test_mcp_url_value = JStringToUtf8(env, test_mcp_url);
  const std::string ha_url_value = JStringToUtf8(env, ha_url);
  const std::string ha_token_value = JStringToUtf8(env, ha_token);
  const std::string ca_info_value = JStringToUtf8(env, ca_info_path);
  const std::string reply_output_mode_value = JStringToUtf8(env, reply_output_mode);

  auto engine = std::make_unique<Engine>();
  try {
    engine->Create(
      path, test_mcp_url_value, ha_url_value, ha_token_value, ca_info_value, reply_output_mode_value
    );
  } catch (const std::exception& error) {
    LOGE("model setup failed: %s", error.what());
    SetLastError(error.what());
    return 0;
  } catch (...) {
    SetLastError("unknown model setup error");
    return 0;
  }
  SetLastError("");
  return static_cast<jlong>(reinterpret_cast<intptr_t>(engine.release()));
}

JNIEXPORT jstring JNICALL
Java_com_gigaedge_android_NativeEngine_nativeIntegrationInfo(JNIEnv* env, jobject /*thiz*/, jlong handle) {
  Engine* engine = FromHandle(handle);
  const std::string json = engine == nullptr ? std::string("{}") : engine->IntegrationInfoJson();
  return env->NewStringUTF(json.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_gigaedge_android_NativeEngine_nativeLastError(JNIEnv* env, jobject /*thiz*/) {
  std::lock_guard<std::mutex> lock(g_error_mutex);
  return env->NewStringUTF(g_last_error.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_gigaedge_android_NativeEngine_nativeStart(JNIEnv* env, jobject /*thiz*/, jlong handle) {
  Engine* engine = FromHandle(handle);
  if (engine == nullptr) {
    return JNI_FALSE;
  }
  try {
    engine->Start();
    return JNI_TRUE;
  } catch (const std::exception& error) {
    SetLastError(error.what());
    return JNI_FALSE;
  }
}

JNIEXPORT void JNICALL
Java_com_gigaedge_android_NativeEngine_nativeStop(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
  if (Engine* engine = FromHandle(handle)) {
    engine->Stop();
  }
}

JNIEXPORT void JNICALL
Java_com_gigaedge_android_NativeEngine_nativeDestroy(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
  if (Engine* engine = FromHandle(handle)) {
    delete engine;
  }
}

JNIEXPORT void JNICALL
Java_com_gigaedge_android_NativeEngine_nativeRequestManualActivation(
  JNIEnv* /*env*/, jobject /*thiz*/, jlong handle
) {
  if (Engine* engine = FromHandle(handle)) {
    engine->RequestManualActivation();
  }
}

JNIEXPORT void JNICALL
Java_com_gigaedge_android_NativeEngine_nativeRequestCancelSession(
  JNIEnv* /*env*/, jobject /*thiz*/, jlong handle
) {
  if (Engine* engine = FromHandle(handle)) {
    engine->RequestCancelSession();
  }
}

JNIEXPORT void JNICALL Java_com_gigaedge_android_NativeEngine_nativePushAudio(
  JNIEnv* env, jobject /*thiz*/, jlong handle, jshortArray pcm, jint length
) {
  Engine* engine = FromHandle(handle);
  if (engine == nullptr || pcm == nullptr || length <= 0) {
    return;
  }
  const jsize array_length = env->GetArrayLength(pcm);
  const jsize count = std::min<jsize>(length, array_length);
  std::vector<int16_t> samples(static_cast<std::size_t>(count));
  env->GetShortArrayRegion(pcm, 0, count, reinterpret_cast<jshort*>(samples.data()));
  engine->PushAudio(samples.data(), samples.size());
}

JNIEXPORT jobjectArray JNICALL
Java_com_gigaedge_android_NativeEngine_nativePollEvent(JNIEnv* env, jobject /*thiz*/, jlong handle) {
  Engine* engine = FromHandle(handle);
  if (engine == nullptr) {
    return nullptr;
  }
  UiEvent event;
  if (!engine->PollEvent(&event)) {
    return nullptr;
  }
  jclass string_class = env->FindClass("java/lang/String");
  if (string_class == nullptr) {
    return nullptr;
  }
  jobjectArray result = env->NewObjectArray(2, string_class, nullptr);
  if (result == nullptr) {
    return nullptr;
  }
  env->SetObjectArrayElement(result, 0, env->NewStringUTF(event.kind.c_str()));
  env->SetObjectArrayElement(result, 1, env->NewStringUTF(event.text.c_str()));
  return result;
}

JNIEXPORT jshortArray JNICALL Java_com_gigaedge_android_NativeEngine_nativePollTtsAudio(
  JNIEnv* env, jobject /*thiz*/, jlong handle, jint timeout_ms
) {
  Engine* engine = FromHandle(handle);
  if (engine == nullptr) {
    return nullptr;
  }
  std::vector<int16_t> pcm;
  int sample_rate = 0;
  if (!engine->PollTts(&pcm, &sample_rate, timeout_ms)) {
    return nullptr;
  }
  jshortArray result = env->NewShortArray(static_cast<jsize>(pcm.size()));
  if (result == nullptr) {
    return nullptr;
  }
  env->SetShortArrayRegion(result, 0, static_cast<jsize>(pcm.size()), reinterpret_cast<jshort*>(pcm.data()));
  return result;
}

JNIEXPORT jint JNICALL
Java_com_gigaedge_android_NativeEngine_nativeGetTtsSampleRate(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
  Engine* engine = FromHandle(handle);
  return engine == nullptr ? 0 : engine->LastTtsSampleRate();
}

JNIEXPORT jstring JNICALL
Java_com_gigaedge_android_NativeEngine_nativeGetWakeDiagnostics(
  JNIEnv* env, jobject /*thiz*/, jlong handle
) {
  Engine* engine = FromHandle(handle);
  const std::string json = engine == nullptr ? std::string("{}") : engine->WakeDiagnosticsJson();
  return env->NewStringUTF(json.c_str());
}

} // extern "C"
