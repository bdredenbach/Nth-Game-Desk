package com.winlator.games;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** Extracts shareable fields from Unreal's crash context. Free-form values stay on the drive. */
final class EpicCrashReport extends DefaultHandler {
    private static final int MAX_XML_BYTES = 512 * 1024;
    private static final Pattern MODULE = Pattern.compile(
            "(?i)(?:EpicGamesLauncher(?:-Win(?:32|64)-Shipping)?|EpicWebHelper|UnrealCEFSubProcess|CrashReportClient|EpicGamesUpdater|EOSSDK-Win(?:32|64)-Shipping|"
            + "libcef|chrome_elf|ntdll|kernel32|kernelbase|ucrtbase|msvcrt|msvcp140(?:_[12]|_atomic_wait|_codecvt_ids)?|vcruntime140(?:_1|_threads)?|tbb(?:malloc)?|"
            + "winhttp|wininet|ws2_32|crypt32|schannel|wined3d|dxgi|d3d(?:9|10|11|12)|opengl32|d3d12core|d3dcompiler_[0-9]{2}|advapi32|"
            + "libgallium_wgl|vulkan-1|libEGL|libGLESv2|dbghelp|user32|ole32|combase)(?:\\.exe|\\.dll)?");
    private static final Pattern FRAME = Pattern.compile("(?i)(?:^|\\s)([^\\s/\\\\]+)\\s+0x[0-9a-f]{1,16}\\s*\\+\\s*(?:0x)?([0-9a-f]{1,8})\\b");
    private static final Pattern EXCEPTION_NAME = Pattern.compile("\\bEXCEPTION_(?:ACCESS_VIOLATION|ILLEGAL_INSTRUCTION|STACK_OVERFLOW|INT_DIVIDE_BY_ZERO|ARRAY_BOUNDS_EXCEEDED|BREAKPOINT|IN_PAGE_ERROR|FLT_[A-Z_]{3,24})\\b");
    private static final Pattern ERROR_CODE = Pattern.compile("(?i)\\b(?:exception(?: code)?|code|HRESULT|DXGI_ERROR_[A-Z_]+|D3D(?:11|12)?(?: Error)?)\\s*[:=(]?\\s*(?:0x)?([0-9a-f]{8})\\b");
    private static final Pattern DXGI = Pattern.compile("\\bDXGI_ERROR_(?:DEVICE_(?:HUNG|REMOVED|RESET)|DRIVER_INTERNAL_ERROR|INVALID_CALL|UNSUPPORTED)\\b");
    private static final Pattern SOURCE = Pattern.compile("(?i)\\[File:\\s*[^\\]\\r\\n]*?([a-zA-Z0-9_][a-zA-Z0-9_.-]{0,70}\\.(?:cpp|c|inl|h))\\s*\\]\\s*\\[Line:\\s*(\\d{1,7})\\s*\\]");
    private static final Pattern UNKNOWN_SOURCE = Pattern.compile("(?i)\\[File:\\s*Unknown\\s*\\]\\s*\\[Line:\\s*(\\d{1,7})\\s*\\]");
    private static final Pattern HRESULT = Pattern.compile("\\b(?:E_INVALIDARG|E_OUTOFMEMORY|E_NOINTERFACE|E_ACCESSDENIED|E_NOTIMPL|E_FAIL)\\b");
    private static final Pattern GRAPHICS_CALL = Pattern.compile("\\b(?:D3D11CreateDevice(?:AndSwapChain)?|CreateTexture2D|CreateSwapChain(?:ForHwnd)?|CreateRenderTargetView|ResizeBuffers|Present)\\b");
    private static final Pattern THREAD = Pattern.compile("(?i)GameThread|RenderingThread(?: [0-9]+)?|RenderThread|RHIThread|SlateLoadingThread|SlateThread|TaskGraphThread(?:[A-Z]{1,3})? [0-9]{1,3}|HttpThread|CrBrowserMain|CrRendererMain|IOThread");
    private final List<String> details = new ArrayList<>();
    private final StringBuilder field = new StringBuilder();
    private int depth, runtimeDepth = -1, threadDepth = -1, fieldDepth = -1;
    private boolean rootFound, crashedThread, hasErrorText;
    private String portable = "", callStack = "", threadName = "", threadStack = "", crashedStack = "";

    static List<String> read(File xml) throws IOException {
        byte[] bytes;
        try (RandomAccessFile in = new RandomAccessFile(xml, "r")) {
            bytes = new byte[(int)Math.min(MAX_XML_BYTES, in.length())];
            in.readFully(bytes);
        }
        boolean little = bytes.length >= 2 && (bytes[0] == (byte)0xff || bytes[1] == 0);
        boolean big = bytes.length >= 2 && (bytes[0] == (byte)0xfe || bytes[0] == 0);
        String text = new String(bytes, little ? StandardCharsets.UTF_16LE : big ? StandardCharsets.UTF_16BE : StandardCharsets.UTF_8);
        if (text.startsWith("\ufeff")) text = text.substring(1);
        if (text.contains("<!DOCTYPE") || text.contains("<!ENTITY")) return new ArrayList<>();
        EpicCrashReport report = new EpicCrashReport();
        try {
            SAXParserFactory.newInstance().newSAXParser().parse(new InputSource(new StringReader(text)), report);
        } catch (ParserConfigurationException | SAXException ignored) {
            // A bounded or interrupted report may still have complete runtime fields before the cut.
        }
        if (report.rootFound) {
            report.addFrames();
            if (report.details.size() == 1)
                report.add(report.hasErrorText ? "The crash message did not contain a recognized exception or component."
                        : "No exception details were available in the saved crash context.");
        }
        return report.details;
    }

    @Override public InputSource resolveEntity(String publicId, String systemId) {
        return new InputSource(new StringReader(""));
    }

    @Override public void startElement(String uri, String local, String name, Attributes attrs) {
        depth++;
        if (depth == 1 && name.equals("FGenericCrashContext")) {
            rootFound = true;
            add("Epic wrote an Unreal crash report.");
        }
        if (!rootFound) return;
        if (depth == 2 && name.equals("RuntimeProperties")) runtimeDepth = depth;
        if (runtimeDepth > 0 && name.equals("Thread") && depth == runtimeDepth + 2) {
            threadDepth = depth;
            crashedThread = false;
            threadName = threadStack = "";
        }
        if (depth == runtimeDepth + 1 || depth == 2 || threadDepth > 0 && depth == threadDepth + 1) {
            switch (name) {
                case "CrashType": case "ExecutableName": case "IsAssert": case "IsEnsure":
                case "MemoryStats.bIsOOM": case "ErrorMessage": case "PCallStack": case "CallStack":
                case "IsCrashed": case "ThreadName":
                    fieldDepth = depth;
                    field.setLength(0);
            }
        }
    }

    @Override public void characters(char[] chars, int start, int length) {
        if (depth == fieldDepth) field.append(chars, start, Math.min(length, 32768 - field.length()));
    }

    @Override public void endElement(String uri, String local, String name) {
        if (depth == fieldDepth) {
            accept(name, field.toString().trim());
            fieldDepth = -1;
        }
        if (depth == threadDepth) {
            if (crashedThread) {
                if (THREAD.matcher(threadName).matches()) add("Unreal marked " + threadName + " as the crashed thread.");
                crashedStack = threadStack;
            }
            threadDepth = -1;
        }
        if (depth == runtimeDepth) runtimeDepth = -1;
        depth--;
    }

    private void accept(String name, String value) {
        boolean yes = value.equalsIgnoreCase("true") || value.equals("1");
        if (threadDepth > 0) {
            if (name.equals("IsCrashed")) crashedThread = yes;
            if (name.equals("ThreadName")) threadName = value;
            if (name.equals("CallStack")) threadStack = value;
            return;
        }
        switch (name) {
            case "CrashType":
                if (value.matches("(?i)Crash|Assert|Ensure|Hang|Stall|GPUCrash|OutOfMemory|OOM|AbnormalShutdown|Unhandled|FatalError"))
                    add("Unreal report type · " + value + ".");
                break;
            case "ExecutableName":
                if (MODULE.matcher(value).matches()) add("Unreal report process · " + value + ".");
                break;
            case "IsAssert": if (yes) add("Unreal recorded an assertion failure."); break;
            case "IsEnsure": if (yes) add("Unreal recorded a failed ensure check."); break;
            case "MemoryStats.bIsOOM": if (yes) add("The crash report records an out-of-memory error."); break;
            case "PCallStack": portable = value; break;
            case "CallStack": callStack = value; break;
            case "ErrorMessage": error(value); break;
        }
    }

    private void error(String message) {
        hasErrorText = !message.isEmpty();
        String lower = message.toLowerCase(Locale.ROOT);
        if (lower.contains("ran out of memory") || lower.contains("out of memory allocating"))
            add("The crash report records an out-of-memory error.");
        if (lower.contains("assertion failed")) add("Unreal recorded an assertion failure.");
        if (lower.contains("gpu crashed") || lower.contains("d3d device being lost")) add("Unreal reported a graphics device failure.");
        Matcher name = EXCEPTION_NAME.matcher(message);
        if (name.find()) {
            if (name.group().equals("EXCEPTION_ACCESS_VIOLATION")) add("The crash report records an access violation.");
            else add("Unreal exception · " + name.group() + ".");
        }
        Matcher code = ERROR_CODE.matcher(message);
        if (code.find()) add("Unreal error code · 0x" + code.group(1).toUpperCase(Locale.ROOT) + ".");
        Matcher dxgi = DXGI.matcher(message);
        if (dxgi.find()) add("Unreal graphics error · " + dxgi.group() + ".");
        Matcher source = SOURCE.matcher(message);
        if (source.find()) add("Unreal source · " + source.group(1) + " line " + source.group(2) + ".");
        else {
            Matcher unknown = UNKNOWN_SOURCE.matcher(message);
            if (unknown.find()) add("Unreal source · unidentified file, line " + unknown.group(1) + ".");
        }
        Matcher hresult = HRESULT.matcher(message);
        if (hresult.find()) add("Unreal HRESULT · " + hresult.group() + ".");
        Matcher graphics = GRAPHICS_CALL.matcher(message);
        if (graphics.find()) add("Unreal's crash message mentions " + graphics.group() + ".");
    }

    private void addFrames() {
        List<String> frames = new ArrayList<>();
        for (String stack : new String[]{portable, crashedStack, callStack}) {
            Matcher m = FRAME.matcher(stack);
            while (m.find() && frames.size() < 12) {
                String module = m.group(1);
                if (MODULE.matcher(module).matches()) frames.add(module + "+0x" + m.group(2));
            }
            if (frames.isEmpty()) {
                for (String line : stack.split("\\r?\\n")) {
                    String module = line.trim();
                    if (MODULE.matcher(module).matches() && frames.size() < 12) frames.add(module);
                }
            }
            if (!frames.isEmpty()) {
                add("Recognized Unreal stack frames in order · " + String.join(" → ", frames) + ".");
                return;
            }
        }
    }

    static String moduleName(String path) {
        String base = path.substring(1 + Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')));
        return MODULE.matcher(base).matches() ? base : "";
    }

    private void add(String detail) {
        if (!details.contains(detail)) details.add(detail);
    }
}
