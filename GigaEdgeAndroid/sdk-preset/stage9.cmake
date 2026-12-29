# Stage 9 (Android): test MCP over Streamable HTTP without Home Assistant.
# Adds the MCP client (`mcp`), the HTTP transport (`mcp_http` + `web` + `web_transport_curl` with static
# curl/OpenSSL) and the Home Assistant adapter nodes (`smart_home_ha`) used against the virtual_house
# endpoint. The Android app connects only when the user enables the separate "Test MCP URL" setting.
set(MODULES
  assistant_core common events features function_calling llm mcp mcp_http model personalization smart_home_ha
  spotter synthesis_text tts web web_transport_curl
)
set(TFLITE_ENABLED ON)       # spotter: hotword.tflite
set(ONNXRUNTIME_ENABLED ON)  # asr / eou / tts: onnx
set(USE_VITS_BACKEND ON)     # tts: the Russian VITS synthesis
set(LLAMA_CPP_ENABLED ON)    # function_calling: function_calling.gguf
