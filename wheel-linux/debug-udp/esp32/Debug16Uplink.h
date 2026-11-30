#pragma once
/* Optional ESP32-C3 status uplink. Include AFTER UART_PORT and WiFi globals.
 * UART1 RX must actually be wired from AT32 USART2 TX as in the user's diagram.
 * Arduino ESP32 core 2.0.4 + ArduinoJson 6.x. No motor commands are sent here.
 */
#include <math.h>
#include <string.h>
#include <esp_system.h>
static WiFiUDP debug16_udp;
static IPAddress debug16_target(192,168,137,1); // Windows PC-Hotspot host; change if relay is elsewhere
static const uint16_t debug16_port=9010;
static uint8_t debug16_buffer[66];
static size_t debug16_used=0;
static uint32_t debug16_seq=0;
static char debug16_boot[32];
static StaticJsonDocument<2048> debug16_doc;
static char debug16_json[1536];
static const char *debug16_keys[16]={"gyro_x","gyro_y","gyro_z","angle_x","angle_y",
    "wheel1_speed","wheel2_speed","wheel3_speed","wheel1_iq","wheel2_iq","wheel3_iq",
    "controlout_m1","controlout_m2","controlout_m3","rc_x","rc_y"};
static void debug16_uplink_begin(){
    snprintf(debug16_boot,sizeof(debug16_boot),"esp-%08lx-%08lx",(unsigned long)esp_random(),(unsigned long)esp_random());
    debug16_udp.begin(8889); // separate from control UDP8888; destination is PC9010
}
static void debug16_emit(){
    uint8_t sum=0;float values[16];
    for(size_t i=1;i<=64;i++)sum=(uint8_t)(sum+debug16_buffer[i]);
    if(sum!=debug16_buffer[65])return;
    memcpy(values,debug16_buffer+1,64);
    for(size_t i=0;i<16;i++)if(!isfinite(values[i]))return;
    uint32_t seq=debug16_seq++;
    if(WiFi.status()!=WL_CONNECTED)return;
    debug16_doc.clear();
    debug16_doc["schema"]="wheel.debug16.v1";debug16_doc["device_id"]="wheel-01";
    debug16_doc["boot_id"]=debug16_boot;debug16_doc["seq"]=seq;debug16_doc["device_ms"]=nullptr;
    debug16_doc["gateway_ms"]=millis();debug16_doc["origin"]="hardware";
    debug16_doc["sequence_origin"]="gateway_parsed_frame";debug16_doc["time_origin"]="gateway_received";
    JsonObject data=debug16_doc.createNestedObject("values");
    for(size_t i=0;i<16;i++)data[debug16_keys[i]]=values[i];
    if(debug16_doc.overflowed()||measureJson(debug16_doc)>=sizeof(debug16_json))return;
    size_t n=serializeJson(debug16_doc,debug16_json,sizeof(debug16_json));
    if(debug16_udp.beginPacket(debug16_target,debug16_port)){
        debug16_udp.write((const uint8_t*)debug16_json,n);debug16_udp.endPacket();
    }
}
static void debug16_uplink_tick(){
    // Bounded nonblocking RX processing. Does not write control UART.
    uint8_t bytes[128];int count=uart_read_bytes(UART_PORT,bytes,sizeof(bytes),0);
    for(int k=0;k<count;k++){
        if(debug16_used==0&&bytes[k]!=0x23)continue;
        debug16_buffer[debug16_used++]=bytes[k];
        if(debug16_used<66)continue;
        uint8_t sum=0;for(size_t i=1;i<=64;i++)sum=(uint8_t)(sum+debug16_buffer[i]);
        if(sum==debug16_buffer[65]){debug16_emit();debug16_used=0;}
        else{
            size_t offset=1;while(offset<66&&debug16_buffer[offset]!=0x23)offset++;
            memmove(debug16_buffer,debug16_buffer+offset,66-offset);debug16_used=66-offset;
        }
    }
}
