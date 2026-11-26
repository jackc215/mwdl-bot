package com.mwdl.bot;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;

/**
 * 一个常驻 su 会话。每条命令后用 echo 哨兵判断输出结束，避免 readLine 阻塞。
 */
public class RootShell {
    private Process proc;
    private OutputStream out;
    private BufferedReader reader;
    private boolean rooted = false;

    public boolean init() {
        try {
            proc = new ProcessBuilder("su").redirectErrorStream(true).start();
            out = proc.getOutputStream();
            reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), "UTF-8"));
            String id = exec("id");
            rooted = id.contains("uid=0");
            return rooted;
        } catch (Exception e) {
            rooted = false;
            return false;
        }
    }

    public boolean isRooted() {
        return rooted;
    }

    public synchronized String exec(String cmd) {
        if (proc == null || out == null || reader == null) return "";
        try {
            out.write((cmd + "\necho __MWDL_DONE__\n").getBytes("UTF-8"));
            out.flush();
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains("__MWDL_DONE__")) break;
                sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public void close() {
        try {
            if (out != null) {
                out.write("exit\n".getBytes("UTF-8"));
                out.flush();
            }
        } catch (IOException ignored) {
        }
        if (proc != null) proc.destroy();
        proc = null;
        out = null;
        reader = null;
    }
}
