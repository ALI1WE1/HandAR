// Host-side test for the native core. Compiles the exact same C++ sources that the NDK
// builds into libhandar_native.so and checks them against the golden vectors produced by the
// Kotlin reference implementation (app/src/test/resources/*.txt).
//
// Build & run from app/src/main/cpp:
//   g++ -std=c++17 -O2 -I. tests/host_test.cpp handar_physics.cpp handar_mesh.cpp handar_yuv.cpp -o build/host_test
//   ./build/host_test ../../test/resources
// (or simply ./tests/run_host_test.sh)
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <fstream>
#include <iostream>
#include <sstream>
#include <string>
#include <vector>

#include "handar_mesh.h"
#include "handar_physics.h"
#include "handar_yuv.h"

namespace {

int g_failures = 0;
constexpr float kPhysicsTolerance = 1e-4f;  // relative, per component
constexpr float kMeshTolerance = 1e-6f;

void fail(const std::string& message) {
    std::cerr << "  FAIL: " << message << "\n";
    ++g_failures;
}

bool nearlyEqual(float a, float b, float tolerance) {
    const float scale = std::max(1.f, std::max(std::fabs(a), std::fabs(b)));
    return std::fabs(a - b) <= tolerance * scale;
}

// ----------------------------------------------------------------------------- physics fixture

struct PhysicsFixture {
    float dt = 0.f;
    int steps = 0;
    int held = -1;
    int cubeCount = 0;
    std::vector<float> params;
    std::vector<float> initial;
    std::vector<int> snapshotSteps;
    std::vector<std::vector<float>> snapshots;
};

bool loadPhysics(const std::string& path, PhysicsFixture& out) {
    std::ifstream in(path);
    if (!in) return false;
    std::string line;
    while (std::getline(in, line)) {
        if (line.empty() || line[0] == '#') continue;
        std::istringstream ls(line);
        std::string key;
        ls >> key;
        if (key == "dt") {
            ls >> out.dt;
        } else if (key == "steps") {
            ls >> out.steps;
        } else if (key == "held") {
            ls >> out.held;
        } else if (key == "params") {
            float v;
            while (ls >> v) out.params.push_back(v);
        } else if (key == "cubes") {
            ls >> out.cubeCount;
        } else if (key == "snap") {
            int step = 0;
            ls >> step;
            out.snapshotSteps.push_back(step);
            out.snapshots.emplace_back();
        } else if (key == "cube") {
            float v;
            std::vector<float>& target = out.snapshots.empty() ? out.initial : out.snapshots.back();
            while (ls >> v) target.push_back(v);
        }
        // "scales" is only needed by the Kotlin fixture reader.
    }
    if (out.cubeCount <= 0 || out.steps <= 0) return false;
    if (static_cast<int>(out.params.size()) != handar::kPhysicsParamCount) return false;
    const std::size_t expected = static_cast<std::size_t>(out.cubeCount) * handar::kCubeStride;
    if (out.initial.size() != expected) return false;
    if (out.snapshotSteps.size() != out.snapshots.size()) return false;
    for (const auto& snapshot : out.snapshots) {
        if (snapshot.size() != expected) return false;
    }
    return true;
}

void testPhysics(const std::string& path) {
    PhysicsFixture fx;
    if (!loadPhysics(path, fx)) {
        fail("cannot load physics fixture: " + path);
        return;
    }

    std::vector<float> state = fx.initial;
    std::size_t nextSnapshot = 0;
    float worst = 0.f;
    int worstStep = 0;
    std::size_t worstIndex = 0;

    for (int step = 1; step <= fx.steps; ++step) {
        handar::physicsStep(state.data(), fx.cubeCount, fx.held, fx.dt, fx.params.data());
        if (nextSnapshot < fx.snapshotSteps.size() && fx.snapshotSteps[nextSnapshot] == step) {
            const std::vector<float>& expected = fx.snapshots[nextSnapshot];
            for (std::size_t i = 0; i < expected.size(); ++i) {
                const float diff = std::fabs(state[i] - expected[i]);
                if (!nearlyEqual(state[i], expected[i], kPhysicsTolerance)) {
                    std::ostringstream msg;
                    msg << "physics step " << step << " cube " << (i / handar::kCubeStride)
                        << " field " << (i % handar::kCubeStride) << ": native=" << state[i]
                        << " expected=" << expected[i];
                    fail(msg.str());
                }
                if (diff > worst) {
                    worst = diff;
                    worstStep = step;
                    worstIndex = i;
                }
            }
            ++nextSnapshot;
        }
    }
    if (nextSnapshot != fx.snapshotSteps.size()) {
        fail("fixture listed " + std::to_string(fx.snapshotSteps.size()) + " snapshots but only " +
             std::to_string(nextSnapshot) + " were reached");
    }
    std::cout << "physics: " << fx.steps << " steps, " << fx.cubeCount << " cubes, "
              << fx.snapshotSteps.size() << " checkpoints, max |native-expected| = " << worst
              << " (step " << worstStep << ", index " << worstIndex << ")\n";
}

// -------------------------------------------------------------------------------- mesh fixture

struct MeshFixture {
    float eps = 0.f;
    int lat = 0;
    int lon = 0;
    int vertexCount = 0;
    int indexCount = 0;
    long long checksum = 0;
    std::vector<std::pair<int, std::vector<float>>> vertices;
    std::vector<std::pair<int, int>> indices;
};

bool loadMesh(const std::string& path, MeshFixture& out) {
    std::ifstream in(path);
    if (!in) return false;
    std::string line;
    while (std::getline(in, line)) {
        if (line.empty() || line[0] == '#') continue;
        std::istringstream ls(line);
        std::string key;
        ls >> key;
        if (key == "eps") {
            ls >> out.eps;
        } else if (key == "lat") {
            ls >> out.lat;
        } else if (key == "lon") {
            ls >> out.lon;
        } else if (key == "vertexCount") {
            ls >> out.vertexCount;
        } else if (key == "indexCount") {
            ls >> out.indexCount;
        } else if (key == "indexChecksum") {
            ls >> out.checksum;
        } else if (key == "v") {
            int index = 0;
            ls >> index;
            std::vector<float> values(8);
            for (float& value : values) ls >> value;
            out.vertices.emplace_back(index, values);
        } else if (key == "i") {
            int position = 0, value = 0;
            ls >> position >> value;
            out.indices.emplace_back(position, value);
        }
    }
    return out.lat > 0 && out.lon > 0 && out.vertexCount > 0;
}

void testMesh(const std::string& path) {
    MeshFixture fx;
    if (!loadMesh(path, fx)) {
        fail("cannot load mesh fixture: " + path);
        return;
    }

    const handar::MeshSizes sizes = handar::cubeMeshSizes(fx.lat, fx.lon);
    if (sizes.vertexCount != fx.vertexCount || sizes.indexCount != fx.indexCount) {
        fail("mesh size mismatch: native=" + std::to_string(sizes.vertexCount) + "/" +
             std::to_string(sizes.indexCount) + " expected=" + std::to_string(fx.vertexCount) + "/" +
             std::to_string(fx.indexCount));
        return;
    }

    std::vector<float> vertices(static_cast<std::size_t>(sizes.vertexCount) * 8);
    std::vector<unsigned short> indices(static_cast<std::size_t>(sizes.indexCount));
    const int written = handar::buildCubeMesh(
        fx.eps, fx.lat, fx.lon, vertices.data(), static_cast<int>(vertices.size()), indices.data(),
        static_cast<int>(indices.size()));
    if (written != fx.indexCount) {
        fail("buildCubeMesh wrote " + std::to_string(written) + " indices, expected " +
             std::to_string(fx.indexCount));
        return;
    }

    long long checksum = 0;
    for (std::size_t i = 0; i < indices.size(); ++i) {
        checksum = (checksum + static_cast<long long>(i + 1) * indices[i]) % 1000000007LL;
    }
    if (checksum != fx.checksum) {
        fail("index checksum mismatch: native=" + std::to_string(checksum) + " expected=" +
             std::to_string(fx.checksum));
    }

    for (const auto& entry : fx.vertices) {
        for (int c = 0; c < 8; ++c) {
            const float actual = vertices[static_cast<std::size_t>(entry.first) * 8 + c];
            const float expected = entry.second[c];
            if (!nearlyEqual(actual, expected, kMeshTolerance)) {
                std::ostringstream msg;
                msg << "vertex " << entry.first << " component " << c << ": native=" << actual
                    << " expected=" << expected;
                fail(msg.str());
            }
        }
    }
    for (const auto& entry : fx.indices) {
        const int actual = indices[static_cast<std::size_t>(entry.first)];
        if (actual != entry.second) {
            fail("index " + std::to_string(entry.first) + ": native=" + std::to_string(actual) +
                 " expected=" + std::to_string(entry.second));
        }
    }
    std::cout << "mesh: " << sizes.vertexCount << " vertices, " << sizes.indexCount
              << " indices, checksum " << checksum << ", " << fx.vertices.size()
              << " sampled vertices, " << fx.indices.size() << " sampled indices\n";
}

// ------------------------------------------------------------------------------- YUV

void testYuv() {
    // 4x2 semi-planar frame (U/V interleaved, pixel stride 2) with two 2x2 chroma blocks.
    constexpr int kWidth = 4;
    constexpr int kHeight = 2;
    const uint8_t y[kWidth * kHeight] = {16, 128, 235, 64, 100, 150, 50, 200};
    const uint8_t u[kWidth] = {128, 0, 200, 0};
    // Each plane pointer starts at its first sample (Android gives V an offset into the interleaved buffer).
    const uint8_t v[kWidth] = {128, 0, 60, 0};
    const uint8_t expected[kWidth * kHeight * 4] = {
        0, 0, 0, 255, 130, 130, 130, 255, 146, 255, 255, 255, 0, 83, 201, 255,
        98, 98, 98, 255, 156, 156, 156, 255, 0, 67, 185, 255, 106, 241, 255, 255};

    uint8_t out[kWidth * kHeight * 4] = {0};
    handar::yuvToRgba(y, kWidth, 1, u, kWidth, 2, v, kWidth, 2, kWidth, kHeight, out, kWidth * 4);

    for (int i = 0; i < kWidth * kHeight * 4; ++i) {
        if (out[i] != expected[i]) {
            fail("yuv byte " + std::to_string(i) + ": native=" + std::to_string(out[i]) +
                 " expected=" + std::to_string(expected[i]));
            return;
        }
    }
    std::cout << "yuv: " << kWidth * kHeight << " pixels match the reference vector\n";
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 2) {
        std::cerr << "usage: host_test <dir with physics_golden.txt and mesh_golden.txt>\n";
        return 2;
    }
    const std::string dir = argv[1];
    testPhysics(dir + "/physics_golden.txt");
    testMesh(dir + "/mesh_golden.txt");
    testYuv();
    if (g_failures > 0) {
        std::cerr << g_failures << " check(s) failed\n";
        return 1;
    }
    std::cout << "all native checks passed\n";
    return 0;
}
