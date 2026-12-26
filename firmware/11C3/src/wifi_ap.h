#pragma once
#include "config.h"
#include <Arduino.h>
#include "storage.h"
#include "player.h"

class WifiAp {
public:
  void begin(Storage*,Player*,const char* (*)(const uint8_t*));
  void update();
  String command(const String&,bool usb);
  bool staConnected() const {return mode==2 && ip!=0;}
  void clearBle();
private:
  Storage* store=nullptr;
  Player* player=nullptr;
  const char* (*enqueue)(const uint8_t*)=nullptr;
  String serialBuf,bleBuf,pending,secret;
  SemaphoreHandle_t lock=nullptr;
  volatile uint32_t ip=0;
  volatile int mode=0;
  void apply(const String&);
  void poll();
};
extern WifiAp wifi;
