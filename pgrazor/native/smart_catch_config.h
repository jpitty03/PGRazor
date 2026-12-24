#pragma once
#include "runtime_transport.h"
#include "smart_catch.h"
#include <string>

// The only reader of the Smart Catcher string (Control.smartCatchConfig()). Every consumer goes through it and
// pgr_smart_parse_settings(), so the size limit and the accepted versions cannot differ between features.
constexpr uint32_t PGR_SMART_CONFIG_SLOT = 7;
inline bool pgr_smart_config_text(const PgrRuntimeTransportApi *transport, std::string &text) {
  char buf[PGR_SMART_CONFIG_MAX + 1];
  uint32_t len = 0;
  if (!transport || transport->get_string(PGR_SMART_CONFIG_SLOT, buf, sizeof(buf), &len) != 0 || len > PGR_SMART_CONFIG_MAX) return false;
  text.assign(buf, len);
  return true;
}
