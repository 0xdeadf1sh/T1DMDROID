#include <jni.h>
#include <sys/stat.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <fstream>
#include <set>
#include <sstream>
#include <string>
#include <vector>

#include "ciphertext-ser.h"
#include "cryptocontext-ser.h"
#include "key/key-ser.h"
#include "scheme/ckksrns/ckksrns-ser.h"
#include "vendor/heads.hpp"

using namespace lbcrypto;
using fh::CC;
using fh::CT;

namespace {

struct JString {
    JNIEnv* env;
    jstring s;
    const char* c;
    JString(JNIEnv* e, jstring str) : env(e), s(str), c(e->GetStringUTFChars(str, nullptr)) {}
    ~JString() { env->ReleaseStringUTFChars(s, c); }
    std::string str() const { return c ? std::string(c) : std::string(); }
};

void throwJava(JNIEnv* env, const char* msg) {
    jclass cls = env->FindClass("com/polyphemus/fhe/FheException");
    if (cls) env->ThrowNew(cls, msg);
}

template <class T>
void saveFile(const std::string& path, const T& obj) {
    const std::string tmp = path + ".tmp";
    if (!Serial::SerializeToFile(tmp, obj, SerType::BINARY)) throw std::runtime_error("cannot write " + path);
    if (std::rename(tmp.c_str(), path.c_str()) != 0) throw std::runtime_error("cannot rename " + path);
}

template <class T>
T loadFile(const std::string& path) {
    T obj;
    if (!Serial::DeserializeFromFile(path, obj, SerType::BINARY)) throw std::runtime_error("cannot read " + path);
    return obj;
}

template <class T>
std::string toBytes(const T& obj) {
    std::stringstream ss;
    Serial::Serialize(obj, ss, SerType::BINARY);
    return ss.str();
}

template <class T>
T fromBytes(const std::string& bytes, const char* what) {
    T obj;
    std::stringstream ss(bytes);
    Serial::Deserialize(obj, ss, SerType::BINARY);
    if (!obj) throw std::runtime_error(std::string("cannot deserialise ") + what);
    return obj;
}

std::string bytesOf(JNIEnv* env, jbyteArray a) {
    const jsize n = env->GetArrayLength(a);
    std::string s(size_t(n), '\0');
    env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte*>(s.data()));
    return s;
}

jbyteArray toJava(JNIEnv* env, const std::string& s) {
    jbyteArray out = env->NewByteArray(jsize(s.size()));
    if (out) env->SetByteArrayRegion(out, 0, jsize(s.size()), reinterpret_cast<const jbyte*>(s.data()));
    return out;
}

void writeText(const std::string& path, const std::string& text) {
    const std::string tmp = path + ".tmp";
    {
        std::ofstream f(tmp, std::ios::binary | std::ios::trunc);
        f << text;
        if (!f) throw std::runtime_error("cannot write " + path);
    }
    if (std::rename(tmp.c_str(), path.c_str()) != 0) throw std::runtime_error("cannot rename " + path);
}

std::set<int32_t> readRotations(const std::string& path) {
    std::ifstream f(path);
    if (!f) throw std::runtime_error("no rotation list in the client directory");
    std::set<int32_t> s;
    int32_t v;
    while (f >> v) s.insert(v);
    return s;
}

void writeEvalKeys(const CC& cc, const std::string& dir) {
    {
        std::ofstream m(dir + "/mult.key.tmp", std::ios::binary | std::ios::trunc);
        if (!cc->SerializeEvalMultKey(m, SerType::BINARY)) throw std::runtime_error("cannot write mult.key");
        m.close();
        if (!m) throw std::runtime_error("cannot write mult.key");
    }
    {
        std::ofstream r(dir + "/rot.key.tmp", std::ios::binary | std::ios::trunc);
        if (!cc->SerializeEvalAutomorphismKey(r, SerType::BINARY)) throw std::runtime_error("cannot write rot.key");
        r.close();
        if (!r) throw std::runtime_error("cannot write rot.key");
    }
    if (std::rename((dir + "/mult.key.tmp").c_str(), (dir + "/mult.key").c_str()) != 0 ||
        std::rename((dir + "/rot.key.tmp").c_str(), (dir + "/rot.key").c_str()) != 0)
        throw std::runtime_error("cannot rename evaluation keys");
}

void releaseAll(const CC& cc) {
    if (cc) {
        cc->ClearEvalMultKeys();
        cc->ClearEvalAutomorphismKeys();
    }
    CryptoContextFactory<DCRTPoly>::ReleaseAllContexts();
}

std::string keygen(const std::string& cdir, const std::string& sdir, const std::string& setId,
                   const std::string& primaryPath, const std::vector<std::string>& otherPaths) {
    const auto& ps = fh::param_set(setId);
    const auto primary = fh::load_layout(primaryPath);
    const auto prim = fh::rotation_indices(primary);
    std::set<int32_t> want(prim.begin(), prim.end());
    const size_t primCount = want.size();
    for (const auto& p : otherPaths) {
        const auto l = fh::load_layout(p);
        if (l.depth != primary.depth) throw std::runtime_error("layouts disagree on multiplicative depth: " + p);
        for (int32_t r : fh::rotation_indices(l)) want.insert(r);
    }
    // One key set serves every model; the contract makes the face set a superset of the others.
    if (want.size() != primCount) throw std::runtime_error("primary layout's rotations do not cover every layout");
    ::chmod(cdir.c_str(), 0700);
    CC cc;
    try {
        cc = fh::make_context(primary.depth, ps);
        auto kp = cc->KeyGen();
        cc->EvalMultKeyGen(kp.secretKey);
        cc->EvalRotateKeyGen(kp.secretKey, std::vector<int32_t>(want.begin(), want.end()));
        saveFile(cdir + "/cc.bin", cc);
        saveFile(sdir + "/cc.bin", cc);
        saveFile(cdir + "/public.key", kp.publicKey);
        std::ifstream hdr(primaryPath, std::ios::binary);
        std::stringstream layout;
        layout << hdr.rdbuf();
        writeText(cdir + "/layout.txt", layout.str());
        std::ostringstream rot;
        for (int32_t r : want) rot << r << '\n';
        writeText(cdir + "/rotations.txt", rot.str());
        writeEvalKeys(cc, sdir);
        std::string sk = toBytes(kp.secretKey);
        releaseAll(cc);
        return sk;
    } catch (...) {
        releaseAll(cc);
        throw;
    }
}

std::string encrypt(const std::string& cdir, const std::string& layoutPath, const std::string& contract,
                    const std::vector<double>& x) {
    const auto l = fh::load_layout(layoutPath);
    const auto client = fh::load_layout(cdir + "/layout.txt");
    if (l.depth != client.depth) throw std::runtime_error("layout depth differs from the key set's");
    if (l.contract != contract)
        throw std::runtime_error("contract mismatch: layout '" + l.contract + "', requested '" + contract + "'");
    const auto have = readRotations(cdir + "/rotations.txt");
    for (int32_t r : fh::rotation_indices(l))
        if (!have.count(r)) throw std::runtime_error("key set lacks a rotation this layout needs");
    if (x.size() != l.d_embed + l.d_cov && x.size() != l.D)
        throw std::runtime_error("input must hold d_embed + d_cov (or D) values");
    for (double v : x)
        if (!std::isfinite(v)) throw std::runtime_error("input contains NaN or Inf");
    fh::check_year_rule(l, x);
    auto cc = loadFile<CC>(cdir + "/cc.bin");
    auto pk = loadFile<PublicKey<DCRTPoly>>(cdir + "/public.key");
    auto pt = cc->MakeCKKSPackedPlaintext(fh::replicate(x, l.D), 1, 0, nullptr, fh::kSlots);
    return toBytes(cc->Encrypt(pk, pt));
}

std::vector<double> decrypt(const std::string& cdir, const std::string& skBytes, const std::string& ctBytes,
                            uint32_t outputs) {
    if (outputs == 0 || outputs > fh::kSlots) throw std::runtime_error("output count out of range");
    auto cc = loadFile<CC>(cdir + "/cc.bin");
    auto sk = fromBytes<PrivateKey<DCRTPoly>>(skBytes, "secret key");
    auto ct = fromBytes<CT>(ctBytes, "ciphertext");
    if (ct->GetCryptoContext() != cc) throw std::runtime_error("ciphertext from a different crypto context");
    if (ct->GetEncodingType() != CKKS_PACKED_ENCODING) throw std::runtime_error("not a CKKS ciphertext");
    Plaintext pt;
    if (!cc->Decrypt(sk, ct, &pt).isValid) throw std::runtime_error("decryption failed");
    pt->SetLength(outputs);
    return pt->GetRealPackedValue();
}

}  // namespace

extern "C" {

JNIEXPORT jbyteArray JNICALL Java_com_polyphemus_fhe_FheNative_keygen(JNIEnv* env, jclass, jstring clientDir,
                                                                jstring serverDir, jstring paramSet,
                                                                jstring primary, jobjectArray others) {
    try {
        std::vector<std::string> paths;
        const jsize n = others ? env->GetArrayLength(others) : 0;
        for (jsize i = 0; i < n; ++i) {
            auto s = static_cast<jstring>(env->GetObjectArrayElement(others, i));
            paths.push_back(JString(env, s).str());
            env->DeleteLocalRef(s);
        }
        return toJava(env, keygen(JString(env, clientDir).str(), JString(env, serverDir).str(),
                                  JString(env, paramSet).str(), JString(env, primary).str(), paths));
    } catch (const std::exception& e) {
        throwJava(env, e.what());
    } catch (...) {
        throwJava(env, "keygen failed");
    }
    return nullptr;
}

JNIEXPORT jbyteArray JNICALL Java_com_polyphemus_fhe_FheNative_encrypt(JNIEnv* env, jclass, jstring clientDir,
                                                                 jstring layout, jstring contract, jdoubleArray x) {
    try {
        std::vector<double> v(size_t(env->GetArrayLength(x)));
        env->GetDoubleArrayRegion(x, 0, jsize(v.size()), v.data());
        return toJava(env, encrypt(JString(env, clientDir).str(), JString(env, layout).str(),
                                   JString(env, contract).str(), v));
    } catch (const std::exception& e) {
        throwJava(env, e.what());
    } catch (...) {
        throwJava(env, "encrypt failed");
    }
    return nullptr;
}

JNIEXPORT jdoubleArray JNICALL Java_com_polyphemus_fhe_FheNative_decrypt(JNIEnv* env, jclass, jstring clientDir,
                                                                   jbyteArray secretKey, jbyteArray ciphertext,
                                                                   jint outputs) {
    try {
        std::string sk = bytesOf(env, secretKey);
        auto y = decrypt(JString(env, clientDir).str(), sk, bytesOf(env, ciphertext), uint32_t(outputs));
        std::fill(sk.begin(), sk.end(), '\0');
        jdoubleArray out = env->NewDoubleArray(jsize(y.size()));
        if (out) env->SetDoubleArrayRegion(out, 0, jsize(y.size()), y.data());
        return out;
    } catch (const std::exception& e) {
        throwJava(env, e.what());
    } catch (...) {
        throwJava(env, "decrypt failed");
    }
    return nullptr;
}

JNIEXPORT jintArray JNICALL Java_com_polyphemus_fhe_FheNative_rotationIndices(JNIEnv* env, jclass, jstring layout) {
    try {
        const auto r = fh::rotation_indices(fh::load_layout(JString(env, layout).str()));
        const std::set<int32_t> s(r.begin(), r.end());
        const std::vector<jint> v(s.begin(), s.end());
        jintArray out = env->NewIntArray(jsize(v.size()));
        if (out) env->SetIntArrayRegion(out, 0, jsize(v.size()), v.data());
        return out;
    } catch (const std::exception& e) {
        throwJava(env, e.what());
    }
    return nullptr;
}

JNIEXPORT jobjectArray JNICALL Java_com_polyphemus_fhe_FheNative_paramSets(JNIEnv* env, jclass) {
    jclass str = env->FindClass("java/lang/String");
    if (!str) return nullptr;
    const jsize n = jsize(std::size(fh::kParamSets));
    jobjectArray out = env->NewObjectArray(n, str, nullptr);
    for (jsize i = 0; out && i < n; ++i) {
        jstring s = env->NewStringUTF(fh::kParamSets[i].id);
        if (!s) return nullptr;
        env->SetObjectArrayElement(out, i, s);
        env->DeleteLocalRef(s);
    }
    return out;
}

}  // extern "C"
