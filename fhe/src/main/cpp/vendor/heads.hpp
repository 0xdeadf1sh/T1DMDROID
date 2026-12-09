// Packed CKKS evaluation of the task heads, u = W1 x + b1:
//   layout v1 (multiplicative depth 4): y = W2 (u * (c2*u + c1)) + b2;
//   layout v2 (multiplicative depth 3): y = W2 (u * (u + A)) + b2 (c2 folded into W1, its sign into W2).
// A v2 header starts with the token "v2"; a v1 header starts with D.
// Matrices use the diagonal method with baby-step/giant-step rotations; x arrives replicated with period D across
// all slots, so rot(x, i)[j] = x[(j + i) mod D]. Layer 2 (O x H, O | H) uses O extended diagonals over H slots and a
// log2(H/O) rotate-and-add fold.
#pragma once

#include <cmath>
#include <cstdint>
#include <fstream>
#include <map>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>

#include "openfhe.h"

namespace fh {

using lbcrypto::Ciphertext;
using lbcrypto::CryptoContext;
using lbcrypto::DCRTPoly;
using lbcrypto::Plaintext;
using CT = Ciphertext<DCRTPoly>;
using CC = CryptoContext<DCRTPoly>;

constexpr uint32_t kMultDepthV1 = 4;
constexpr uint32_t kMultDepthV2 = 3;
constexpr uint32_t kScaleBits = 45;
constexpr uint32_t kFirstModBits = 60;
constexpr uint32_t kSlots = 1 << 13;     // every parameter set; sparse packing in larger rings
constexpr uint32_t kBaby = 32;

// Parameter sets (docs/contract.md §5): one security level and ring dimension each.
struct ParamSet {
    const char* id;
    lbcrypto::SecurityLevel level;
    uint32_t ring;
};

inline constexpr ParamSet kParamSets[] = {
    {"q128", lbcrypto::HEStd_128_quantum, 1 << 14},
    {"q192", lbcrypto::HEStd_192_quantum, 1 << 15},
    {"q256", lbcrypto::HEStd_256_quantum, 1 << 15},
};
constexpr uint32_t kMaxRingDim = 1 << 15;

inline const ParamSet& param_set(const std::string& id) {
    for (const auto& s : kParamSets)
        if (id == s.id) return s;
    throw std::runtime_error("unknown parameter set " + id);
}

struct Layout {
    uint32_t version = 1, depth = kMultDepthV1;
    uint32_t D = 0, H = 0, O = 0, d_embed = 0, d_cov = 0;
    // optional key=value tokens on header line 1 (face contract): the client year rule the inputs must obey
    std::string contract;
    bool has_year_max = false;
    double year_max = 0;
    uint32_t year_slot = 0;
    bool has_hinges = false;
    uint32_t year_hinge_slot = 0;
    std::vector<double> year_knots;
};

struct Packed : Layout {
    std::vector<double> W1, b1, c1, c2, A, W2, b2;     // row-major; v1 uses c1/c2, v2 uses A
};

inline Layout load_layout(const std::string& path) {      // heads_packed.hdr or the client's layout.txt
    Layout l;
    std::ifstream f(path);
    std::string first;
    if (!(f >> first)) throw std::runtime_error("cannot read layout " + path);
    if (first == "v2") {
        l.version = 2;
        l.depth = kMultDepthV2;
        if (!(f >> l.D)) throw std::runtime_error("cannot read layout " + path);
    } else {
        try {
            size_t pos = 0;
            const unsigned long d = std::stoul(first, &pos);
            if (pos != first.size() || d > 0xffffffffUL) throw std::invalid_argument(first);
            l.D = uint32_t(d);
        } catch (const std::exception&) {
            throw std::runtime_error("unknown layout header in " + path);
        }
    }
    if (!(f >> l.H >> l.O >> l.d_embed >> l.d_cov)) throw std::runtime_error("cannot read layout " + path);
    std::string rest, tok;
    std::getline(f, rest);
    std::istringstream ts(rest);
    while (ts >> tok) {
        const auto eq = tok.find('=');
        if (eq == std::string::npos) throw std::runtime_error("malformed header token " + tok);
        const std::string k = tok.substr(0, eq), v = tok.substr(eq + 1);
        if (k == "contract") {
            l.contract = v;
        } else if (k == "year_max") {
            l.year_max = std::stod(v);
            l.has_year_max = true;
        } else if (k == "year_slot") {
            l.year_slot = uint32_t(std::stoul(v));
        } else if (k == "year_hinge_slot") {
            l.year_hinge_slot = uint32_t(std::stoul(v));
            l.has_hinges = true;
        } else if (k == "year_knots") {
            std::istringstream ks(v);
            std::string kv;
            while (std::getline(ks, kv, ',')) l.year_knots.push_back(std::stod(kv));
        }   // unknown keys are ignored
    }
    if (!l.D || !l.H || !l.O) throw std::runtime_error("layout has a zero dimension");
    if (kSlots % l.D || kSlots % l.H || l.H % l.O || l.H < l.D || l.d_embed + l.d_cov > l.D)
        throw std::runtime_error("layout does not tile the slot count");
    return l;
}

// Client year rule (face contract): year slot <= (year_max - 2000)/50 and every year hinge = relu(year - k)/50.
inline void check_year_rule(const Layout& l, const std::vector<double>& x, size_t off = 0) {
    if (!l.has_year_max) return;
    constexpr double tol = 1e-6;
    if (l.year_slot >= l.d_embed + l.d_cov) throw std::runtime_error("year_slot outside the input");
    const double ys = x[off + l.year_slot];
    if (ys > (l.year_max - 2000.0) / 50.0 + tol) throw std::runtime_error("year above the contract's year_max");
    if (l.has_hinges) {
        if (l.year_hinge_slot + l.year_knots.size() > l.d_embed + l.d_cov) throw std::runtime_error("hinges outside the input");
        const double year = ys * 50.0 + 2000.0;
        for (size_t j = 0; j < l.year_knots.size(); ++j)
            if (std::abs(x[off + l.year_hinge_slot + j] - std::max(0.0, year - l.year_knots[j]) / 50.0) > tol)
                throw std::runtime_error("year hinge inconsistent with the year slot");
    }
}

inline Packed load_packed(const std::string& dir) {
    Packed p;
    static_cast<Layout&>(p) = load_layout(dir + "/heads_packed.hdr");
    std::ifstream hdr(dir + "/heads_packed.hdr");
    std::string first;
    std::getline(hdr, first);
    std::ifstream bin(dir + "/heads_packed.bin", std::ios::binary);
    if (!bin) throw std::runtime_error("missing heads_packed.bin");
    std::map<std::string, std::vector<double>*> dst{{"W1", &p.W1}, {"b1", &p.b1}, {"W2", &p.W2}, {"b2", &p.b2}};
    if (p.version == 2) {
        dst["A"] = &p.A;
    } else {
        dst["c1"] = &p.c1;
        dst["c2"] = &p.c2;
    }
    std::string name;
    uint64_t off, r, c;
    while (hdr >> name >> off >> r >> c) {
        auto it = dst.find(name);
        if (it == dst.end()) throw std::runtime_error("unknown array " + name);
        it->second->resize(r * c);
        bin.seekg(static_cast<std::streamoff>(off));
        bin.read(reinterpret_cast<char*>(it->second->data()), static_cast<std::streamsize>(r * c * sizeof(double)));
        if (!bin) throw std::runtime_error("short read for " + name);
    }
    if (p.W1.size() != size_t(p.H) * p.D || p.W2.size() != size_t(p.O) * p.H || p.b1.size() != p.H ||
        p.b2.size() != p.O ||
        (p.version == 2 ? p.A.size() != p.H : (p.c1.size() != p.H || p.c2.size() != p.H)))
        throw std::runtime_error("packed model arrays have inconsistent shapes");
    return p;
}

// Rotation indices needed by evaluate(): baby steps, giant steps of both layers, and the replication of the hidden
// vector with period H.
inline std::vector<int32_t> rotation_indices(const Layout& l) {
    std::vector<int32_t> r;
    for (uint32_t b = 1; b < kBaby; ++b) r.push_back(int32_t(b));
    for (uint32_t g = kBaby; g < std::max(l.D, l.O); g += kBaby) r.push_back(int32_t(g));
    for (uint32_t s = l.H; s < kSlots; s <<= 1) r.push_back(-int32_t(s));
    for (uint32_t s = l.H / 2; s >= l.O && s > 0; s >>= 1) r.push_back(int32_t(s));
    return r;
}

inline std::vector<double> rotate(const std::vector<double>& v, int64_t k) {      // out[j] = v[(j + k) mod n]
    const int64_t n = int64_t(v.size());
    std::vector<double> o(v.size());
    for (int64_t j = 0; j < n; ++j) o[size_t(j)] = v[size_t(((j + k) % n + n) % n)];
    return o;
}

// Diagonal-method matrix with n diagonals: diag i holds M[j mod rows][(j + i) mod cols] in slot j for j < span,
// pre-rotated by -giant offset. Square-ish (rows >= cols): n = cols, span = rows. Extended (rows | cols): n = rows,
// span = cols, followed by a fold over slots with stride rows.
struct DiagMatrix {
    uint32_t n = 0;
    std::vector<int> present;
    std::vector<Plaintext> pt;
};

inline DiagMatrix encode_diagonals(const CC& cc, const std::vector<double>& M, uint32_t rows, uint32_t cols,
                                   uint32_t level, bool extended) {
    DiagMatrix dm;
    const uint32_t n = extended ? rows : cols, span = extended ? cols : rows;
    dm.n = n;
    dm.present.assign(n, 0);
    dm.pt.resize(n);
    for (uint32_t i = 0; i < n; ++i) {
        std::vector<double> d(kSlots, 0.0);
        bool nz = false;
        for (uint32_t j = 0; j < span; ++j) {
            double v = M[size_t(j % rows) * cols + (j + i) % cols];
            d[j] = v;
            nz |= v != 0.0;
        }
        if (!nz) continue;
        const uint32_t g = (i / kBaby) * kBaby;
        dm.present[i] = 1;
        dm.pt[i] = cc->MakeCKKSPackedPlaintext(rotate(d, -int64_t(g)), 1, level, nullptr, kSlots);
    }
    return dm;
}

inline Plaintext encode_vec(const CC& cc, const std::vector<double>& v, uint32_t level) {
    std::vector<double> d(kSlots, 0.0);
    std::copy(v.begin(), v.end(), d.begin());
    return cc->MakeCKKSPackedPlaintext(d, 1, level, nullptr, kSlots);
}

// y = sum_g rot( sum_b diag[g+b] (.) rot(x, b), g ), input replicated with period cols.
inline CT matvec(const CC& cc, const CT& x, const DiagMatrix& dm) {
    const uint32_t M = cc->GetRingDimension() * 2;
    auto pre = cc->EvalFastRotationPrecompute(x);
    std::vector<CT> baby(kBaby);
    baby[0] = x;
    for (uint32_t b = 1; b < kBaby && b < dm.n; ++b) baby[b] = cc->EvalFastRotation(x, b, M, pre);
    CT acc;
    for (uint32_t g = 0; g < dm.n; g += kBaby) {
        CT inner;
        for (uint32_t b = 0; b < kBaby && g + b < dm.n; ++b) {
            if (!dm.present[g + b]) continue;
            auto t = cc->EvalMult(baby[b], dm.pt[g + b]);
            inner = inner ? cc->EvalAdd(inner, t) : t;
        }
        if (!inner) continue;
        if (g) inner = cc->EvalRotate(inner, int32_t(g));
        acc = acc ? cc->EvalAdd(acc, inner) : inner;
    }
    if (!acc) throw std::runtime_error("all-zero matrix");
    return acc;
}

struct Server {
    CC cc;
    Packed p;
    DiagMatrix L1, L2;
    mutable Plaintext b1, c1, c2, A, b2;     // EvalAdd(ct, Plaintext&) takes a non-const reference in 1.6.1

    // evaluate() runs in the ciphertext's context; equal ring, moduli and scales share plaintexts.
    bool can_share(const CC& o) const {
        if (o == cc) return true;
        auto a = std::dynamic_pointer_cast<lbcrypto::CryptoParametersCKKSRNS>(cc->GetCryptoParameters());
        auto b = std::dynamic_pointer_cast<lbcrypto::CryptoParametersCKKSRNS>(o->GetCryptoParameters());
        if (!a || !b || *cc->GetElementParams() != *o->GetElementParams()) return false;
        for (uint32_t l = 0; l <= p.depth; ++l)
            if (a->GetScalingFactorReal(l) != b->GetScalingFactorReal(l)) return false;
        return true;
    }

    Server(CC cc_, Packed p_) : cc(std::move(cc_)), p(std::move(p_)) {
        L1 = encode_diagonals(cc, p.W1, p.H, p.D, 0, false);
        b1 = encode_vec(cc, p.b1, 1);
        if (p.version == 2) {
            A = encode_vec(cc, p.A, 1);
            L2 = encode_diagonals(cc, p.W2, p.O, p.H, 2, true);
            b2 = encode_vec(cc, p.b2, 3);
        } else {
            c2 = encode_vec(cc, p.c2, 1);
            c1 = encode_vec(cc, p.c1, 2);
            L2 = encode_diagonals(cc, p.W2, p.O, p.H, 3, true);
            b2 = encode_vec(cc, p.b2, 4);
        }
    }

    // FIXEDMANUAL levels. v1: x 0 -> u 1 -> w 2 -> v 3 -> y 4. v2: x 0 -> u 1 -> v 2 -> y 3.
    CT evaluate(const CT& x) const {
        const CC& cc = x->GetCryptoContext();
        if (!can_share(cc)) throw std::runtime_error("ciphertext ring or moduli differ from the encoded model");
        if (p.version == 2) {
            auto u = cc->EvalAdd(cc->Rescale(matvec(cc, x, L1)), b1);
            auto v = cc->Rescale(cc->EvalMult(u, cc->EvalAdd(u, A)));
            for (uint32_t s = p.H; s < kSlots; s <<= 1) v = cc->EvalAdd(v, cc->EvalRotate(v, -int32_t(s)));
            auto t = matvec(cc, v, L2);
            for (uint32_t s = p.H / 2; s >= p.O && s > 0; s >>= 1) t = cc->EvalAdd(t, cc->EvalRotate(t, int32_t(s)));
            return cc->EvalAdd(cc->Rescale(t), b2);
        }
        auto u = cc->Rescale(matvec(cc, x, L1));
        u = cc->EvalAdd(u, b1);
        auto w = cc->Rescale(cc->EvalMult(u, c2));
        w = cc->EvalAdd(w, c1);
        auto u2 = cc->LevelReduce(u, nullptr, 1);
        auto v = cc->Rescale(cc->EvalMult(u2, w));
        for (uint32_t s = p.H; s < kSlots; s <<= 1) v = cc->EvalAdd(v, cc->EvalRotate(v, -int32_t(s)));
        auto t = matvec(cc, v, L2);
        for (uint32_t s = p.H / 2; s >= p.O && s > 0; s >>= 1) t = cc->EvalAdd(t, cc->EvalRotate(t, int32_t(s)));
        return cc->EvalAdd(cc->Rescale(t), b2);
    }
};

inline CC make_context(uint32_t depth, const ParamSet& ps) {
    if (depth != kMultDepthV1 && depth != kMultDepthV2) throw std::runtime_error("unsupported multiplicative depth");
    lbcrypto::CCParams<lbcrypto::CryptoContextCKKSRNS> params;
    params.SetMultiplicativeDepth(depth);
    params.SetScalingModSize(kScaleBits);
    params.SetFirstModSize(kFirstModBits);
    params.SetRingDim(ps.ring);
    params.SetBatchSize(kSlots);
    params.SetScalingTechnique(lbcrypto::FIXEDMANUAL);
    params.SetSecurityLevel(ps.level);
    auto cc = lbcrypto::GenCryptoContext(params);
    if (cc->GetRingDimension() != ps.ring) throw std::runtime_error("ring dimension of parameter set not honoured");
    cc->Enable(lbcrypto::PKE);
    cc->Enable(lbcrypto::KEYSWITCH);
    cc->Enable(lbcrypto::LEVELEDSHE);
    return cc;
}

// Client-side packing: the input [embedding | covariates] zero-padded to D slots and replicated across all slots.
inline std::vector<double> replicate(const std::vector<double>& x, uint32_t D) {
    if (x.size() > D) throw std::runtime_error("input longer than the model's D");
    std::vector<double> v(kSlots);
    for (uint32_t j = 0; j < kSlots; ++j) v[j] = j % D < x.size() ? x[j % D] : 0.0;
    return v;
}

// The server accepts only fresh, well-formed client ciphertexts under its own context; checked before any Eval so a
// malformed input cannot reach OpenFHE internals (some fail inside OpenMP regions or dereference missing elements).
inline void check_input(const CC& cc, const CT& ct, uint32_t depth) {
    const uint32_t n = cc->GetRingDimension();
    const auto rp = std::dynamic_pointer_cast<lbcrypto::CryptoParametersRLWE<DCRTPoly>>(cc->GetCryptoParameters());
    bool known = false;
    for (const auto& s : kParamSets) known |= rp && s.ring == n && s.level == rp->GetStdLevel();
    if (!known || cc->GetElementParams()->GetParams().size() != depth + 1)
        throw std::runtime_error("server context does not match the runtime's parameters");
    if (!ct || ct->GetCryptoContext() != cc) throw std::runtime_error("ciphertext from a different crypto context");
    if (ct->GetEncodingType() != lbcrypto::CKKS_PACKED_ENCODING) throw std::runtime_error("not a CKKS ciphertext");
    if (ct->GetLevel() != 0 || ct->GetNoiseScaleDeg() != 1 || ct->GetSlots() != kSlots)
        throw std::runtime_error("ciphertext is not a fresh level-0 encryption with the expected slot count");
    const auto& els = ct->GetElements();
    if (els.size() != 2) throw std::runtime_error("ciphertext must have exactly two elements");
    const auto& ref = cc->GetElementParams()->GetParams();
    for (const auto& e : els) {
        if (!e.GetParams() || e.GetFormat() != Format::EVALUATION || e.GetNumOfElements() != depth + 1 ||
            e.GetRingDimension() != n || *e.GetParams() != *cc->GetElementParams())
            throw std::runtime_error("ciphertext elements do not match the context");
        const auto& tw = e.GetAllElements();       // serialised towers carry their own params, format and vectors
        for (size_t i = 0; i < tw.size(); ++i) {
            const auto& t = tw[i];
            if (t.IsEmpty() || !t.GetParams() || t.GetFormat() != Format::EVALUATION || *t.GetParams() != *ref[i] ||
                t.GetValues().GetLength() != n || t.GetValues().GetModulus() != ref[i]->GetModulus())
                throw std::runtime_error("ciphertext towers do not match the context");
            const auto& v = t.GetValues();
            const auto q = ref[i]->GetModulus();
            for (uint32_t k = 0; k < n; ++k)
                if (v[k] >= q) throw std::runtime_error("ciphertext coefficient out of range");
        }
    }
    const double sf = ct->GetScalingFactor();
    auto ckks = std::dynamic_pointer_cast<lbcrypto::CryptoParametersCKKSRNS>(cc->GetCryptoParameters());
    if (!ckks) throw std::runtime_error("server context is not CKKS");
    if (!std::isfinite(sf) || std::abs(sf - ckks->GetScalingFactorReal(0)) > 1e-6 * sf)
        throw std::runtime_error("unexpected scaling factor");
    const auto& keys = lbcrypto::CryptoContextImpl<DCRTPoly>::GetAllEvalMultKeys();
    if (keys.find(ct->GetKeyTag()) == keys.end()) throw std::runtime_error("no evaluation key for this ciphertext");
}

}  // namespace fh
