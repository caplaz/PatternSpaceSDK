import Testing
import PatternSpaceSDKClient

@Suite struct PatternSpaceClientErrorTests {
    @Test func disconnectedErrorDescription() {
        #expect(PatternSpaceClientError.disconnected.errorDescription == "The server closed the connection")
    }

    @Test func disconnectedLocalizedDescription() {
        // Verify the LocalizedError conformance surfaces through the base Error protocol,
        // so callers using error.localizedDescription (e.g. RemoteClientModel) get a readable string.
        let error: Error = PatternSpaceClientError.disconnected
        #expect(error.localizedDescription == "The server closed the connection")
    }

    @Test func connectionRefusedErrorDescription() {
        #expect(PatternSpaceClientError.connectionRefused(httpStatus: 401).errorDescription
                == "The host refused the connection (HTTP 401)")
    }

    @Test func timedOutErrorDescription() {
        #expect(PatternSpaceClientError.timedOut("device.status").errorDescription
                == "The host did not answer device.status in time")
    }

    @Test func featureUnavailableErrorDescription() {
        #expect(PatternSpaceClientError.featureUnavailable("calibrationLUTUpload").errorDescription
                == "The host does not support calibrationLUTUpload")
    }

    @Test func invalidArgumentErrorDescription() {
        #expect(PatternSpaceClientError.invalidArgument("a chunk must not be empty").errorDescription
                == "Invalid argument: a chunk must not be empty")
    }

    @Test func invalidResponseErrorDescription() {
        #expect(PatternSpaceClientError.invalidResponse("no upload id").errorDescription
                == "Invalid response: no upload id")
    }
}
