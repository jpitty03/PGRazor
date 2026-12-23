#pragma once
#include <stdint.h>
struct PgrSharedMetadataOutput;
// Trading between two of the user's own accounts (T1|token|enabled|op|a|b on slot 12). One command moves the
// trade with one friend as far as this account can take it; Java switches accounts between commands.
void pgr_trade_tick(uint64_t tid,const PgrSharedMetadataOutput *metadata);
void pgr_trade_stop();
