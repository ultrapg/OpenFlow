/*
 * Copyright 2026 OpenFlow Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

#ifndef OPENFLOW_SAMSUNG_HEADER_PARSER_H_
#define OPENFLOW_SAMSUNG_HEADER_PARSER_H_

#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

namespace openflow::samsung {

struct ParsedBufferSection {
    int64_t start_offset = 0;
    int64_t end_offset = 0;
    bool present = false;
};

struct ParsedSeparatedWeight {
    ParsedBufferSection buf;
    std::string signature;
};

struct ParsedSamsungHeader {
    bool has_valid_header = false;
    uint32_t version = 0;
    ParsedBufferSection dispatch_binary_buf;
    bool use_external_weights = false;
    std::vector<std::string> external_weights;
    std::vector<ParsedSeparatedWeight> separated_weights;
};

namespace detail {

inline bool InBounds(size_t offset, size_t len, size_t total) {
    return offset <= total && len <= (total - offset);
}

inline uint16_t ReadU16(const uint8_t* base, size_t offset) {
    uint16_t v = 0;
    std::memcpy(&v, base + offset, sizeof(v));
    return v;
}

inline int32_t ReadI32(const uint8_t* base, size_t offset) {
    int32_t v = 0;
    std::memcpy(&v, base + offset, sizeof(v));
    return v;
}

inline uint32_t ReadU32(const uint8_t* base, size_t offset) {
    uint32_t v = 0;
    std::memcpy(&v, base + offset, sizeof(v));
    return v;
}

inline int64_t ReadI64(const uint8_t* base, size_t offset) {
    int64_t v = 0;
    std::memcpy(&v, base + offset, sizeof(v));
    return v;
}

class FbTable {
public:
    FbTable(const uint8_t* buf, size_t total, size_t table_pos)
        : buf_(buf), total_(total), table_pos_(table_pos) {
        if (!InBounds(table_pos, sizeof(int32_t), total)) {
            return;
        }
        int32_t vtable_rel = ReadI32(buf_, table_pos_);
        int64_t vt_pos = static_cast<int64_t>(table_pos_) - static_cast<int64_t>(vtable_rel);
        if (vt_pos < 0 || !InBounds(static_cast<size_t>(vt_pos), 4, total_)) {
            return;
        }
        vtable_pos_ = static_cast<size_t>(vt_pos);
        uint16_t vt_bytes = ReadU16(buf_, vtable_pos_);
        if (vt_bytes < 4 || !InBounds(vtable_pos_, vt_bytes, total_)) {
            return;
        }
        vtable_size_ = vt_bytes;
        valid_ = true;
    }

    bool valid() const { return valid_; }

    size_t FieldOffset(size_t vtable_byte_offset) const {
        if (!valid_ || vtable_byte_offset + 2 > vtable_size_) {
            return 0;
        }
        uint16_t rel = ReadU16(buf_, vtable_pos_ + vtable_byte_offset);
        if (rel == 0) {
            return 0;
        }
        size_t pos = table_pos_ + rel;
        return pos < total_ ? pos : 0;
    }

    bool ReadUint32Field(size_t vtable_byte_offset, uint32_t* out) const {
        size_t f = FieldOffset(vtable_byte_offset);
        if (f == 0 || !InBounds(f, sizeof(uint32_t), total_)) return false;
        *out = ReadU32(buf_, f);
        return true;
    }

    bool ReadInt64Field(size_t vtable_byte_offset, int64_t* out) const {
        size_t f = FieldOffset(vtable_byte_offset);
        if (f == 0 || !InBounds(f, sizeof(int64_t), total_)) return false;
        *out = ReadI64(buf_, f);
        return true;
    }

    bool ReadBoolField(size_t vtable_byte_offset, bool default_val) const {
        size_t f = FieldOffset(vtable_byte_offset);
        if (f == 0 || !InBounds(f, 1, total_)) return default_val;
        return buf_[f] != 0;
    }

    bool ReadTableField(size_t vtable_byte_offset, FbTable* out_table) const {
        size_t f = FieldOffset(vtable_byte_offset);
        if (f == 0 || !InBounds(f, sizeof(uint32_t), total_)) return false;
        uint32_t rel = ReadU32(buf_, f);
        if (rel == 0 || !InBounds(f, rel, total_)) return false;
        *out_table = FbTable(buf_, total_, f + rel);
        return out_table->valid();
    }

    bool ReadStringAt(size_t offset_slot, std::string* out) const {
        if (!InBounds(offset_slot, sizeof(uint32_t), total_)) return false;
        uint32_t rel = ReadU32(buf_, offset_slot);
        size_t str_obj = offset_slot + rel;
        if (!InBounds(str_obj, sizeof(uint32_t), total_)) return false;
        uint32_t len = ReadU32(buf_, str_obj);
        if (!InBounds(str_obj + sizeof(uint32_t), len, total_)) return false;
        out->assign(reinterpret_cast<const char*>(buf_ + str_obj + sizeof(uint32_t)), len);
        return true;
    }

    bool ReadStringField(size_t vtable_byte_offset, std::string* out) const {
        size_t f = FieldOffset(vtable_byte_offset);
        if (f == 0) return false;
        return ReadStringAt(f, out);
    }

    bool ReadVectorHeader(size_t vtable_byte_offset, size_t* vec_elems_start, uint32_t* count) const {
        size_t f = FieldOffset(vtable_byte_offset);
        if (f == 0 || !InBounds(f, sizeof(uint32_t), total_)) return false;
        uint32_t rel = ReadU32(buf_, f);
        size_t vec_obj = f + rel;
        if (!InBounds(vec_obj, sizeof(uint32_t), total_)) return false;
        *count = ReadU32(buf_, vec_obj);
        *vec_elems_start = vec_obj + sizeof(uint32_t);
        return InBounds(*vec_elems_start, static_cast<size_t>(*count) * sizeof(uint32_t), total_);
    }

    const uint8_t* buf() const { return buf_; }
    size_t total() const { return total_; }

private:
    const uint8_t* buf_;
    size_t total_;
    size_t table_pos_;
    size_t vtable_pos_ = 0;
    size_t vtable_size_ = 0;
    bool valid_ = false;
};

inline bool ParseBufferSection(const FbTable& table, ParsedBufferSection* out) {
    if (!table.valid()) return false;
    int64_t start_off = 0;
    int64_t end_off = 0;
    table.ReadInt64Field(4, &start_off);
    table.ReadInt64Field(6, &end_off);
    if (start_off < 0 || end_off < start_off) return false;
    out->start_offset = start_off;
    out->end_offset = end_off;
    out->present = true;
    return true;
}

}  // namespace detail

/**
 * Bounds-checked FlatBuffers parser for `litert.samsung.schema.LiteRTSamsungHeader` ("LSSH").
 * Returns `has_valid_header == false` when the buffer does not carry an LSSH header (legacy raw `.nnc`).
 */
inline ParsedSamsungHeader ParseLiteRtSamsungHeader(const void* data, size_t total_size) {
    ParsedSamsungHeader parsed;
    if (data == nullptr || total_size < 12) {
        return parsed;
    }
    const auto* bytes = static_cast<const uint8_t*>(data);
    // FlatBuffers file_identifier sits at bytes [4..7]
    if (std::memcmp(bytes + 4, "LSSH", 4) != 0) {
        return parsed;
    }

    uint32_t root_offset = detail::ReadU32(bytes, 0);
    detail::FbTable root(bytes, total_size, root_offset);
    if (!root.valid()) {
        return parsed;
    }

    uint32_t schema_version = 0;
    root.ReadUint32Field(4, &schema_version);

    detail::FbTable dispatch_table(bytes, total_size, 0);
    if (!root.ReadTableField(6, &dispatch_table)) {
        return parsed;
    }

    detail::FbTable buf_section_table(bytes, total_size, 0);
    if (!dispatch_table.ReadTableField(4, &buf_section_table)) {
        return parsed;
    }
    ParsedBufferSection dispatch_buf;
    if (!detail::ParseBufferSection(buf_section_table, &dispatch_buf)) {
        return parsed;
    }

    parsed.version = schema_version;
    parsed.dispatch_binary_buf = dispatch_buf;
    parsed.use_external_weights = dispatch_table.ReadBoolField(6, false);

    size_t ext_start = 0;
    uint32_t ext_count = 0;
    if (dispatch_table.ReadVectorHeader(8, &ext_start, &ext_count)) {
        parsed.external_weights.reserve(ext_count);
        for (uint32_t i = 0; i < ext_count; ++i) {
            std::string sig;
            if (!dispatch_table.ReadStringAt(ext_start + static_cast<size_t>(i) * sizeof(uint32_t), &sig)) {
                return ParsedSamsungHeader{};
            }
            parsed.external_weights.push_back(std::move(sig));
        }
    }

    size_t sep_start = 0;
    uint32_t sep_count = 0;
    if (root.ReadVectorHeader(8, &sep_start, &sep_count)) {
        parsed.separated_weights.reserve(sep_count);
        for (uint32_t i = 0; i < sep_count; ++i) {
            size_t elem_slot = sep_start + static_cast<size_t>(i) * sizeof(uint32_t);
            uint32_t rel = detail::ReadU32(bytes, elem_slot);
            if (!detail::InBounds(elem_slot, rel, total_size)) {
                return ParsedSamsungHeader{};
            }
            detail::FbTable sep_table(bytes, total_size, elem_slot + rel);
            if (!sep_table.valid()) {
                return ParsedSamsungHeader{};
            }
            detail::FbTable w_buf_table(bytes, total_size, 0);
            if (!sep_table.ReadTableField(4, &w_buf_table)) {
                return ParsedSamsungHeader{};
            }
            ParsedSeparatedWeight item;
            if (!detail::ParseBufferSection(w_buf_table, &item.buf)) {
                return ParsedSamsungHeader{};
            }
            sep_table.ReadStringField(6, &item.signature);
            parsed.separated_weights.push_back(std::move(item));
        }
    }

    parsed.has_valid_header = true;
    return parsed;
}

}  // namespace openflow::samsung

#endif  // OPENFLOW_SAMSUNG_HEADER_PARSER_H_
