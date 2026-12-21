package com.linkchat.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;

/**
 * 启动后打印本机与局域网访问地址，方便演示和同学联机。
 */
@Component
public class StartupInfoPrinter implements CommandLineRunner {

    @Value("${server.port:8080}")
    private int port;

    @Override
    public void run(String... args) {
        System.out.println();
        System.out.println("==============================================================");
        System.out.println("  LinkChat 链聊 启动成功！");
        System.out.println("  本机访问地址  : http://localhost:" + port);
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface ni = interfaces.nextElement();
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) {
                    continue;
                }
                Enumeration<InetAddress> addresses = ni.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress addr = addresses.nextElement();
                    if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) {
                        System.out.println("  局域网访问地址: http://" + addr.getHostAddress() + ":" + port);
                    }
                }
            }
        } catch (Exception ignored) {
            // 获取网卡失败不影响启动
        }
        System.out.println("  同一 Wi-Fi 下的同学可用局域网地址访问，多开浏览器窗口即可多人聊天");
        System.out.println("==============================================================");
        System.out.println();
    }
}