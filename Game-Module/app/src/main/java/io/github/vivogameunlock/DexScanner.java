package io.github.vivogameunlock;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Lightweight pure-Java DEX reader and lazy bytecode inspector.
 * Allows dynamic discovery of obfuscated classes, methods, and fields across Vivo/iQOO ROMs
 * without shipping any native libraries or external bytecode dependencies.
 */
public final class DexScanner {
    // Instruction length in 16-bit code units for every Dalvik opcode 0x00..0xFF (0 = unused/invalid).
    private static final byte[] OP_WIDTH = {
        // 0x00..0x0F
        1, 1, 2, 3, 1, 2, 3, 1, 2, 3, 1, 1, 1, 1, 1, 1,
        // 0x10..0x1F
        1, 1, 1, 2, 3, 2, 2, 3, 5, 2, 2, 3, 2, 1, 1, 2,
        // 0x20..0x2F
        2, 1, 2, 2, 3, 3, 3, 1, 1, 2, 3, 3, 3, 2, 2, 2,
        // 0x30..0x3F
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 0, 0,
        // 0x40..0x4F
        0, 0, 0, 0, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        // 0x50..0x5F
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        // 0x60..0x6F
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 3,
        // 0x70..0x7F
        3, 3, 3, 0, 3, 3, 3, 3, 3, 0, 0, 1, 1, 1, 1, 1,
        // 0x80..0x8F
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0x90..0x9F
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        // 0xA0..0xAF
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        // 0xB0..0xBF
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0xC0..0xCF
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0xD0..0xDF
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        // 0xE0..0xEF
        2, 2, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        // 0xF0..0xFF
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 4, 4, 3, 3, 2, 2
    };

    private DexScanner() { }

    public static String toClassName(String descriptor) {
        if (descriptor == null) return "";
        if (descriptor.startsWith("L") && descriptor.endsWith(";")) {
            return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
        }
        return descriptor;
    }

    public static String toDescriptor(String className) {
        if (className == null) return "";
        if (className.startsWith("L") && className.endsWith(";")) return className;
        return "L" + className.replace('.', '/') + ";";
    }

    public static DexIndex openApk(File apkOrJar) throws IOException {
        List<DexUnit> units = new ArrayList<>();
        try (ZipFile zip = new ZipFile(apkOrJar)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            List<ZipEntry> dexEntries = new ArrayList<>();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String name = e.getName();
                if (!e.isDirectory() && name.startsWith("classes") && name.endsWith(".dex") && !name.contains("/")) {
                    dexEntries.add(e);
                }
            }
            dexEntries.sort((a, b) -> a.getName().compareTo(b.getName()));
            for (ZipEntry e : dexEntries) {
                units.add(parseDex(readAll(zip.getInputStream(e))));
            }
        }
        return new DexIndex(units);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
            byte[] buf = new byte[16384];
            int n;
            while ((n = stream.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    public static final class DexIndex {
        final List<DexUnit> units;
        private final Map<String, DexClass> byClassName = new HashMap<>();
        private final Map<String, DexClass> byDescriptor = new HashMap<>();

        DexIndex(List<DexUnit> units) {
            this.units = units;
            for (DexUnit u : units) {
                for (DexClass c : u.classes) {
                    byClassName.putIfAbsent(c.className, c);
                    byDescriptor.putIfAbsent(c.descriptor, c);
                }
            }
        }

        public DexClass findClass(String className) {
            if (className == null) return null;
            DexClass c = byClassName.get(className);
            return c != null ? c : byDescriptor.get(className);
        }

        public List<DexClass> allClasses() {
            return new ArrayList<>(byClassName.values());
        }

        public List<DexClass> classesWithPrefix(String prefix) {
            List<DexClass> out = new ArrayList<>();
            for (DexClass c : byClassName.values()) {
                if (c.className.startsWith(prefix)) out.add(c);
            }
            return out;
        }

        public List<DexClass> classesReferencingString(String exactOrSubstring, boolean exact) {
            List<DexClass> out = new ArrayList<>();
            for (DexUnit u : units) {
                Set<Integer> matchedIds = u.findStringIds(exactOrSubstring, exact);
                if (matchedIds.isEmpty()) continue;
                for (DexClass c : u.classes) {
                    if (c.referencesAnyStringId(matchedIds)) out.add(c);
                }
            }
            return out;
        }

        public List<DexMethod> methodsReferencingString(String exactOrSubstring, boolean exact) {
            List<DexMethod> out = new ArrayList<>();
            for (DexUnit u : units) {
                Set<Integer> matchedIds = u.findStringIds(exactOrSubstring, exact);
                if (matchedIds.isEmpty()) continue;
                for (DexClass c : u.classes) {
                    for (DexMethod m : c.methods()) {
                        if (m.referencesAnyStringId(matchedIds)) out.add(m);
                    }
                }
            }
            return out;
        }
    }

    public static final class DexField {
        public final String ownerDescriptor;
        public final String name;
        public final String typeDescriptor;
        public final int accessFlags;

        DexField(String ownerDescriptor, String name, String typeDescriptor, int accessFlags) {
            this.ownerDescriptor = ownerDescriptor;
            this.name = name;
            this.typeDescriptor = typeDescriptor;
            this.accessFlags = accessFlags;
        }
    }

    public static final class CallRef {
        public final String ownerDescriptor;
        public final String ownerClassName;
        public final String name;
        public final String proto;

        CallRef(String ownerDescriptor, String name, String proto) {
            this.ownerDescriptor = ownerDescriptor;
            this.ownerClassName = toClassName(ownerDescriptor);
            this.name = name;
            this.proto = proto;
        }
    }

    public static final class FieldRef {
        public final String ownerDescriptor;
        public final String ownerClassName;
        public final String name;
        public final String typeDescriptor;
        public final boolean isWrite;

        FieldRef(String ownerDescriptor, String name, String typeDescriptor, boolean isWrite) {
            this.ownerDescriptor = ownerDescriptor;
            this.ownerClassName = toClassName(ownerDescriptor);
            this.name = name;
            this.typeDescriptor = typeDescriptor;
            this.isWrite = isWrite;
        }
    }

    public static final class MethodBody {
        public final Set<String> strings;
        public final List<CallRef> calls;
        public final List<FieldRef> fields;

        MethodBody(Set<String> strings, List<CallRef> calls, List<FieldRef> fields) {
            this.strings = strings;
            this.calls = calls;
            this.fields = fields;
        }

        public boolean hasString(String s) {
            return strings.contains(s);
        }

        public boolean hasStringContaining(String sub) {
            for (String s : strings) {
                if (s.contains(sub)) return true;
            }
            return false;
        }

        public boolean callsMethod(String ownerDesc, String methodName, String proto) {
            for (CallRef c : calls) {
                if ((ownerDesc == null || ownerDesc.equals(c.ownerDescriptor))
                        && (methodName == null || methodName.equals(c.name))
                        && (proto == null || proto.equals(c.proto))) {
                    return true;
                }
            }
            return false;
        }

        public boolean accessesField(String ownerDesc, String fieldName, String typeDesc) {
            for (FieldRef f : fields) {
                if ((ownerDesc == null || ownerDesc.equals(f.ownerDescriptor))
                        && (fieldName == null || fieldName.equals(f.name))
                        && (typeDesc == null || typeDesc.equals(f.typeDescriptor))) {
                    return true;
                }
            }
            return false;
        }
    }

    public static final class DexMethod {
        final DexUnit unit;
        public final String ownerDescriptor;
        public final String ownerClassName;
        public final String name;
        public final String returnType;
        public final List<String> paramTypes;
        public final String proto;
        public final int accessFlags;
        final int codeOff;
        private volatile MethodBody cachedBody;
        private volatile int[] cachedStringIds;

        DexMethod(DexUnit unit, String ownerDescriptor, String name, String returnType,
                  List<String> paramTypes, String proto, int accessFlags, int codeOff) {
            this.unit = unit;
            this.ownerDescriptor = ownerDescriptor;
            this.ownerClassName = toClassName(ownerDescriptor);
            this.name = name;
            this.returnType = returnType;
            this.paramTypes = paramTypes;
            this.proto = proto;
            this.accessFlags = accessFlags;
            this.codeOff = codeOff;
        }

        public MethodBody body() {
            MethodBody b = cachedBody;
            if (b != null) return b;
            b = unit.decodeMethodBody(codeOff);
            cachedBody = b;
            return b;
        }

        boolean referencesAnyStringId(Set<Integer> targetIds) {
            if (codeOff == 0) return false;
            int[] ids = cachedStringIds;
            if (ids == null) {
                ids = unit.extractStringIds(codeOff);
                cachedStringIds = ids;
            }
            for (int id : ids) {
                if (targetIds.contains(id)) return true;
            }
            return false;
        }

        public boolean hasParams(String... expected) {
            if (paramTypes.size() != expected.length) return false;
            for (int i = 0; i < expected.length; i++) {
                if (!expected[i].equals(paramTypes.get(i))) return false;
            }
            return true;
        }
    }

    public static final class DexClass {
        final DexUnit unit;
        public final String descriptor;
        public final String className;
        public final String superDescriptor;
        public final int accessFlags;
        final int classDataOff;
        private volatile List<DexField> cachedFields;
        private volatile List<DexMethod> cachedMethods;

        DexClass(DexUnit unit, String descriptor, String superDescriptor, int accessFlags, int classDataOff) {
            this.unit = unit;
            this.descriptor = descriptor;
            this.className = toClassName(descriptor);
            this.superDescriptor = superDescriptor;
            this.accessFlags = accessFlags;
            this.classDataOff = classDataOff;
        }

        private void ensureParsed() {
            if (cachedMethods != null) return;
            synchronized (this) {
                if (cachedMethods != null) return;
                List<DexField> fs = new ArrayList<>();
                List<DexMethod> ms = new ArrayList<>();
                if (classDataOff > 0) {
                    unit.parseClassData(classDataOff, descriptor, fs, ms);
                }
                cachedFields = Collections.unmodifiableList(fs);
                cachedMethods = Collections.unmodifiableList(ms);
            }
        }

        public List<DexField> fields() {
            ensureParsed();
            return cachedFields;
        }

        public List<DexMethod> methods() {
            ensureParsed();
            return cachedMethods;
        }

        /**
         * Resolves the static field name of an enum constant by walking {@code <clinit>},
         * working even when ProGuard/R8 obfuscated enum field names (e.g. {@code A, B, C})
         * while preserving the string name passed to {@code Enum.<init>(String, int)}.
         */
        public String findEnumFieldName(String constantName) {
            if (constantName == null) return null;
            for (DexField f : fields()) {
                if (descriptor.equals(f.typeDescriptor) && constantName.equals(f.name)) {
                    return f.name;
                }
            }
            for (DexMethod m : methods()) {
                if ("<clinit>".equals(m.name)) {
                    String found = unit.findEnumFieldInClinit(m.codeOff, descriptor, constantName);
                    if (found != null) return found;
                }
            }
            return null;
        }

        boolean referencesAnyStringId(Set<Integer> targetIds) {
            for (DexMethod m : methods()) {
                if (m.referencesAnyStringId(targetIds)) return true;
            }
            return false;
        }
    }

    static final class DexUnit {
        final byte[] data;
        final int stringCount, stringOff;
        final int typeCount, typeOff;
        final int protoCount, protoOff;
        final int fieldCount, fieldOff;
        final int methodCount, methodOff;
        final String[] stringCache;
        final List<DexClass> classes;

        DexUnit(byte[] data, int stringCount, int stringOff, int typeCount, int typeOff,
                int protoCount, int protoOff, int fieldCount, int fieldOff,
                int methodCount, int methodOff, List<DexClass> classes) {
            this.data = data;
            this.stringCount = stringCount;
            this.stringOff = stringOff;
            this.typeCount = typeCount;
            this.typeOff = typeOff;
            this.protoCount = protoCount;
            this.protoOff = protoOff;
            this.fieldCount = fieldCount;
            this.fieldOff = fieldOff;
            this.methodCount = methodCount;
            this.methodOff = methodOff;
            this.stringCache = new String[stringCount];
            this.classes = classes;
        }

        int u32(int off) {
            return (data[off] & 0xff)
                    | ((data[off + 1] & 0xff) << 8)
                    | ((data[off + 2] & 0xff) << 16)
                    | ((data[off + 3] & 0xff) << 24);
        }

        int u16(int off) {
            return (data[off] & 0xff) | ((data[off + 1] & 0xff) << 8);
        }

        String string(int idx) {
            if (idx < 0 || idx >= stringCount) return "";
            String s = stringCache[idx];
            if (s != null) return s;
            int off = u32(stringOff + idx * 4);
            int[] pos = {off};
            readUleb(pos); // utf16_size
            int start = pos[0];
            int end = start;
            while (end < data.length && data[end] != 0) end++;
            s = new String(data, start, end - start, StandardCharsets.UTF_8);
            stringCache[idx] = s;
            return s;
        }

        Set<Integer> findStringIds(String needle, boolean exact) {
            Set<Integer> ids = new HashSet<>();
            for (int i = 0; i < stringCount; i++) {
                String s = string(i);
                if (exact ? s.equals(needle) : s.contains(needle)) {
                    ids.add(i);
                }
            }
            return ids;
        }

        String type(int idx) {
            if (idx < 0 || idx >= typeCount) return "";
            return string(u32(typeOff + idx * 4));
        }

        String protoReturn(int protoIdx) {
            return type(u32(protoOff + protoIdx * 12 + 4));
        }

        List<String> protoParams(int protoIdx) {
            int paramsOff = u32(protoOff + protoIdx * 12 + 8);
            if (paramsOff == 0) return Collections.emptyList();
            int size = u32(paramsOff);
            List<String> list = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                list.add(type(u16(paramsOff + 4 + i * 2)));
            }
            return list;
        }

        String protoString(int protoIdx) {
            StringBuilder sb = new StringBuilder("(");
            for (String p : protoParams(protoIdx)) sb.append(p);
            sb.append(')').append(protoReturn(protoIdx));
            return sb.toString();
        }

        int readUleb(int[] pos) {
            int result = 0;
            int shift = 0;
            while (true) {
                int b = data[pos[0]++] & 0xff;
                result |= (b & 0x7f) << shift;
                if ((b & 0x80) == 0) return result;
                shift += 7;
            }
        }

        void parseClassData(int off, String ownerDesc, List<DexField> fieldsOut, List<DexMethod> methodsOut) {
            int[] pos = {off};
            int staticFields = readUleb(pos);
            int instanceFields = readUleb(pos);
            int directMethods = readUleb(pos);
            int virtualMethods = readUleb(pos);
            readEncodedFields(pos, staticFields, ownerDesc, fieldsOut);
            readEncodedFields(pos, instanceFields, ownerDesc, fieldsOut);
            readEncodedMethods(pos, directMethods, ownerDesc, methodsOut);
            readEncodedMethods(pos, virtualMethods, ownerDesc, methodsOut);
        }

        private void readEncodedFields(int[] pos, int count, String ownerDesc, List<DexField> out) {
            int idx = 0;
            for (int i = 0; i < count; i++) {
                idx += readUleb(pos);
                int access = readUleb(pos);
                if (idx >= 0 && idx < fieldCount) {
                    int fo = fieldOff + idx * 8;
                    String typeDesc = type(u16(fo + 2));
                    String name = string(u32(fo + 4));
                    out.add(new DexField(ownerDesc, name, typeDesc, access));
                }
            }
        }

        private void readEncodedMethods(int[] pos, int count, String ownerDesc, List<DexMethod> out) {
            int idx = 0;
            for (int i = 0; i < count; i++) {
                idx += readUleb(pos);
                int access = readUleb(pos);
                int codeOff = readUleb(pos);
                if (idx >= 0 && idx < methodCount) {
                    int mo = methodOff + idx * 8;
                    int protoIdx = u16(mo + 2);
                    String name = string(u32(mo + 4));
                    List<String> params = protoParams(protoIdx);
                    String ret = protoReturn(protoIdx);
                    StringBuilder proto = new StringBuilder("(");
                    for (String p : params) proto.append(p);
                    proto.append(')').append(ret);
                    out.add(new DexMethod(this, ownerDesc, name, ret, params, proto.toString(), access, codeOff));
                }
            }
        }

        int[] extractStringIds(int codeOff) {
            if (codeOff <= 0 || codeOff + 16 > data.length) return new int[0];
            int insnsSize = u32(codeOff + 12);
            int start = codeOff + 16;
            if (insnsSize <= 0 || start + insnsSize * 2 > data.length) return new int[0];
            int[] tmp = new int[8];
            int count = 0;
            int pc = 0;
            while (pc < insnsSize) {
                int unit = u16(start + pc * 2);
                int op = unit & 0xff;
                if (op == 0 && unit != 0) {
                    int skip = payloadWidth(start, pc, insnsSize, unit);
                    pc += Math.max(1, skip);
                    continue;
                }
                if (op == 0x1a && pc + 1 < insnsSize) {
                    int sid = u16(start + (pc + 1) * 2);
                    if (count == tmp.length) {
                        int[] grown = new int[tmp.length * 2];
                        System.arraycopy(tmp, 0, grown, 0, count);
                        tmp = grown;
                    }
                    tmp[count++] = sid;
                } else if (op == 0x1b && pc + 2 < insnsSize) {
                    int sid = u32(start + (pc + 1) * 2);
                    if (count == tmp.length) {
                        int[] grown = new int[tmp.length * 2];
                        System.arraycopy(tmp, 0, grown, 0, count);
                        tmp = grown;
                    }
                    tmp[count++] = sid;
                }
                int w = OP_WIDTH[op];
                pc += w > 0 ? w : 1;
            }
            if (count == tmp.length) return tmp;
            int[] exact = new int[count];
            System.arraycopy(tmp, 0, exact, 0, count);
            return exact;
        }

        MethodBody decodeMethodBody(int codeOff) {
            if (codeOff <= 0 || codeOff + 16 > data.length) {
                return new MethodBody(Collections.emptySet(), Collections.emptyList(), Collections.emptyList());
            }
            int insnsSize = u32(codeOff + 12);
            int start = codeOff + 16;
            if (insnsSize <= 0 || start + insnsSize * 2 > data.length) {
                return new MethodBody(Collections.emptySet(), Collections.emptyList(), Collections.emptyList());
            }
            Set<String> strings = new LinkedHashSet<>();
            List<CallRef> calls = new ArrayList<>();
            List<FieldRef> fields = new ArrayList<>();
            int pc = 0;
            while (pc < insnsSize) {
                int unit = u16(start + pc * 2);
                int op = unit & 0xff;
                if (op == 0 && unit != 0) {
                    pc += Math.max(1, payloadWidth(start, pc, insnsSize, unit));
                    continue;
                }
                if (op == 0x1a && pc + 1 < insnsSize) {
                    strings.add(string(u16(start + (pc + 1) * 2)));
                } else if (op == 0x1b && pc + 2 < insnsSize) {
                    strings.add(string(u32(start + (pc + 1) * 2)));
                } else if (((op >= 0x6e && op <= 0x72) || (op >= 0x74 && op <= 0x78)) && pc + 2 < insnsSize) {
                    int mid = u16(start + (pc + 1) * 2);
                    if (mid >= 0 && mid < methodCount) {
                        int mo = methodOff + mid * 8;
                        String owner = type(u16(mo));
                        String proto = protoString(u16(mo + 2));
                        String name = string(u32(mo + 4));
                        calls.add(new CallRef(owner, name, proto));
                    }
                } else if (op >= 0x52 && op <= 0x6d && pc + 1 < insnsSize) {
                    int fid = u16(start + (pc + 1) * 2);
                    if (fid >= 0 && fid < fieldCount) {
                        int fo = fieldOff + fid * 8;
                        String owner = type(u16(fo));
                        String typeDesc = type(u16(fo + 2));
                        String name = string(u32(fo + 4));
                        boolean isWrite = (op >= 0x59 && op <= 0x5f) || (op >= 0x67 && op <= 0x6d);
                        fields.add(new FieldRef(owner, name, typeDesc, isWrite));
                    }
                }
                int w = OP_WIDTH[op];
                pc += w > 0 ? w : 1;
            }
            return new MethodBody(strings, calls, fields);
        }

        String findEnumFieldInClinit(int codeOff, String enumDesc, String constantName) {
            if (codeOff <= 0 || codeOff + 16 > data.length) return null;
            int insnsSize = u32(codeOff + 12);
            int start = codeOff + 16;
            if (insnsSize <= 0 || start + insnsSize * 2 > data.length) return null;
            boolean sawMatch = false;
            int pc = 0;
            while (pc < insnsSize) {
                int unit = u16(start + pc * 2);
                int op = unit & 0xff;
                if (op == 0 && unit != 0) {
                    pc += Math.max(1, payloadWidth(start, pc, insnsSize, unit));
                    continue;
                }
                if (op == 0x1a && pc + 1 < insnsSize) {
                    String s = string(u16(start + (pc + 1) * 2));
                    if (constantName.equals(s)) sawMatch = true;
                } else if (op == 0x1b && pc + 2 < insnsSize) {
                    String s = string(u32(start + (pc + 1) * 2));
                    if (constantName.equals(s)) sawMatch = true;
                } else if (op == 0x69 && pc + 1 < insnsSize) { // sput-object
                    int fid = u16(start + (pc + 1) * 2);
                    if (fid >= 0 && fid < fieldCount) {
                        int fo = fieldOff + fid * 8;
                        String owner = type(u16(fo));
                        String typeDesc = type(u16(fo + 2));
                        String name = string(u32(fo + 4));
                        if (enumDesc.equals(owner) && enumDesc.equals(typeDesc)) {
                            if (sawMatch) return name;
                        }
                    }
                }
                int w = OP_WIDTH[op];
                pc += w > 0 ? w : 1;
            }
            return null;
        }

        private int payloadWidth(int start, int pc, int insnsSize, int ident) {
            if (ident == 0x0100 && pc + 2 < insnsSize) {
                int size = u16(start + (pc + 1) * 2);
                return size * 2 + 4;
            }
            if (ident == 0x0200 && pc + 2 < insnsSize) {
                int size = u16(start + (pc + 1) * 2);
                return size * 4 + 2;
            }
            if (ident == 0x0300 && pc + 4 <= insnsSize) {
                int elemWidth = u16(start + (pc + 1) * 2);
                int size = u32(start + (pc + 2) * 2);
                return ((size * elemWidth) + 1) / 2 + 4;
            }
            return 1;
        }
    }

    private static DexUnit parseDex(byte[] data) throws IOException {
        if (data.length < 112 || data[0] != 'd' || data[1] != 'e' || data[2] != 'x' || data[3] != '\n') {
            throw new IOException("Invalid DEX header");
        }
        int stringCount = readInt(data, 56);
        int stringOff = readInt(data, 60);
        int typeCount = readInt(data, 64);
        int typeOff = readInt(data, 68);
        int protoCount = readInt(data, 72);
        int protoOff = readInt(data, 76);
        int fieldCount = readInt(data, 80);
        int fieldOff = readInt(data, 84);
        int methodCount = readInt(data, 88);
        int methodOff = readInt(data, 92);
        int classCount = readInt(data, 96);
        int classOff = readInt(data, 100);
        List<DexClass> classes = new ArrayList<>(classCount);
        DexUnit unit = new DexUnit(data, stringCount, stringOff, typeCount, typeOff,
                protoCount, protoOff, fieldCount, fieldOff, methodCount, methodOff, classes);
        for (int i = 0; i < classCount; i++) {
            int off = classOff + i * 32;
            String desc = unit.type(unit.u32(off));
            int access = unit.u32(off + 4);
            int superIdx = unit.u32(off + 8);
            String superDesc = superIdx == -1 ? "" : unit.type(superIdx);
            int classDataOff = unit.u32(off + 24);
            classes.add(new DexClass(unit, desc, superDesc, access, classDataOff));
        }
        return unit;
    }

    private static int readInt(byte[] d, int off) {
        return (d[off] & 0xff)
                | ((d[off + 1] & 0xff) << 8)
                | ((d[off + 2] & 0xff) << 16)
                | ((d[off + 3] & 0xff) << 24);
    }
}
