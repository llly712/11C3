#include "wifi_ap.h"
#include <WiFi.h>
#include <esp_random.h>
#include <esp_wifi.h>
#include <mbedtls/md.h>

static WiFiServer server(TX_WIFI_PORT);
static WiFiClient client;
static uint8_t challenge[16], request[32];
static size_t used=0;
static uint32_t lastRx=0;
static Preferences guard;
static uint32_t stableAt=0;
static uint32_t applyAfter=0;

static String decode(const String& value){
  String out;
  if(value.length()%2) return "";
  for(unsigned i=0;i<value.length();i+=2){
    if(!isxdigit(value[i]) || !isxdigit(value[i+1])) return "";
    int v=strtol(value.substring(i,i+2).c_str(),nullptr,16);
    if(!v) return "";
    out+=(char)v;
  }
  return out;
}

static bool parseNet(const String& cfg,String& ssid,String& pass,String& code){
  if(cfg=="0") return true;
  if(!cfg.startsWith("1:") && !cfg.startsWith("2:")) return false;
  int a=cfg.indexOf(':',2);
  if(a<4 || a>66) return false;
  int b=cfg.indexOf(':',a+1);
  if(b<a+17 || b>a+127) return false;
  ssid=decode(cfg.substring(2,a));
  pass=decode(cfg.substring(a+1,b));
  code=cfg.substring(b+1);
  if(ssid.isEmpty() || pass.length()<8 || code.length()<12 || code.length()>32) return false;
  for(unsigned i=0;i<code.length();i++) if(!isalnum(code[i])) return false;
  return true;
}

void WifiAp::begin(Storage* st,Player* pl,const char* (*send)(const uint8_t*)){
  lock=xSemaphoreCreateMutex();
  store=st;player=pl;enqueue=send;
  WiFi.persistent(false);
  guard.begin("netboot",false);
  if(guard.getBool("starting",false)){
    store->saveNetwork("0");
    guard.remove("starting");
    Serial.println("[wifi] interrupted start, safe mode");
  }else if(store->network()!="0"){
    pending=store->network();
    applyAfter=millis()+2000;
  }
}
void WifiAp::clearBle(){
  if(lock && xSemaphoreTake(lock,portMAX_DELAY)){
    bleBuf="";
    xSemaphoreGive(lock);
  }
}
String WifiAp::command(const String& c,bool usb){
  if(c=="NET?") return "W"+String(mode)+":"+IPAddress((uint32_t)ip).toString();
  if(!lock || !xSemaphoreTake(lock,pdMS_TO_TICKS(200)))return "NET:busy";
  String& buf=usb?serialBuf:bleBuf;
  String reply="NET:invalid";
  if(c=="NETBEGIN"){buf="";reply="NET:ok";}
  else if(c.startsWith("NET+") && buf.length()+c.length()-4<=232){
    buf+=c.substring(4);
    reply="NET:ok";
  }else if(c=="NETSAVE" || c=="NETOFF"){
    String name,pass,key;
    if(c=="NETOFF") buf="0";
    if(parseNet(buf,name,pass,key)){
      if(store->saveNetwork(buf)){pending=buf;applyAfter=millis()+600;reply="NET:saved";}
      else reply="NET:storage";
    }
    buf="";
  }
  xSemaphoreGive(lock);
  return reply;
}
void WifiAp::apply(const String& cfg){
  if(ip){client.stop();server.end();}
  ip=0;mode=0;secret="";
  if(stableAt){guard.remove("starting");stableAt=0;}
  if(WiFi.getMode()!=WIFI_OFF) WiFi.mode(WIFI_OFF);
  String ssid,pass;
  if(!parseNet(cfg,ssid,pass,secret) || cfg=="0")return;
  if(!guard.putBool("starting",true)){mode=3;return;}
  stableAt=millis()+12000;
  Serial.println("[wifi] radio init");
  delay(100);
  if(!WiFi.mode(WIFI_STA)){mode=3;return;}
  delay(150);
  Serial.printf("[wifi] STA init heap=%u\n",ESP.getFreeHeap());
  esp_wifi_set_max_tx_power(20);
  delay(150);
  mode=cfg[0]-'0';
  if(mode==1){
    if(!WiFi.softAP(ssid.c_str(),pass.c_str()))mode=3;
  }else{
    WiFi.setAutoReconnect(true);
    WiFi.begin(ssid.c_str(),pass.c_str());
  }
  Serial.printf("[wifi] mode=%d\n",(int)mode);
}
static bool tag(const String& key,const uint8_t* data,size_t len,uint8_t* out){
  uint8_t digest[32];
  if(mbedtls_md_hmac(mbedtls_md_info_from_type(MBEDTLS_MD_SHA256),
      (const uint8_t*)key.c_str(),key.length(),data,len,digest)!=0)return false;
  memcpy(out,digest,16);
  return true;
}
void WifiAp::poll(){
  if(!client.connected()){
    client=server.accept();
    if(!client)return;
    client.setNoDelay(true);
    esp_fill_random(challenge,16);
    if(client.write(challenge,16)!=16)client.stop();
    lastRx=millis();used=0;
    return;
  }
  if(millis()-lastRx>6000){client.stop();return;}
  if(!client.available())return;
  int count=client.read(request+used,sizeof(request)-used);
  if(count<=0)return;
  used+=count;
  if(used<sizeof(request))return;
  used=0;
  uint8_t msg[33],mac[16];
  memcpy(msg,challenge,16);
  memcpy(msg+16,request,16);
  if(!tag(secret,msg,32,mac)){client.stop();return;}
  uint8_t diff=0;
  for(int i=0;i<16;i++)diff|=mac[i]^request[16+i];
  if(diff){client.stop();return;}
  lastRx=millis();
  uint8_t rc=player->state()==Player::PLAYING?1:0;
  if(!rc && request[0]){
    uint8_t sum=0,frame[12];
    for(int i=2;i<=13;i++)sum+=request[i];
    if(request[0]!=0xeb || request[1]!=0x90 || request[2]!=11 || request[3]!=0xd9 ||
       request[14]!=sum || request[15]!=0xed)rc=2;
    else {
      memcpy(frame,request+3,11);
      frame[11]=0x96+sum-11;
      if(strcmp(enqueue(frame),"OK:queued")!=0)rc=2;
    }
  }
  uint8_t response[33];
  response[0]=rc;
  esp_fill_random(response+1,16);
  memcpy(msg+16,response,17);
  if(!tag(secret,msg,33,response+17) || client.write(response,33)!=33){client.stop();return;}
  memcpy(challenge,response+1,16);
}
void WifiAp::update(){
  String cfg;
  if(lock && xSemaphoreTake(lock,0)){
    if(pending.length() && (int32_t)(millis()-applyAfter)>=0){cfg=pending;pending="";}
    xSemaphoreGive(lock);
  }
  if(cfg.length())apply(cfg);
  if(stableAt && (int32_t)(millis()-stableAt)>=0){guard.remove("starting");stableAt=0;}
  if(mode!=1 && mode!=2)return;
  uint32_t now=mode==1?(uint32_t)WiFi.softAPIP():(WiFi.status()==WL_CONNECTED?(uint32_t)WiFi.localIP():0);
  if(now!=ip){
    client.stop();server.end();ip=now;
    if(ip)server.begin();
  }
  if(ip)poll();
}
