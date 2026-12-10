import Foundation
@testable import Thi360

enum AnalysisR23Fixtures {
    static let mathSubjectId = "00000000-0000-7000-8200-000000000201"
    static let litSubjectId = "00000000-0000-7000-8200-000000000202"
    static let physSubjectId = "00000000-0000-7000-8200-000000000203"
    static let chemSubjectId = "00000000-0000-7000-8200-000000000204"
    static let bioSubjectId = "00000000-0000-7000-8200-000000000205"

    struct StrandSpec {
        let key: String
        let name: String
        let actual: Int
        let required: Int
        let missing: Int
    }

    static let mathSixteenStrands: [StrandSpec] = [
        StrandSpec(key: "TOAN-S01", name: "Hàm số bậc hai và đồ thị", actual: 4, required: 5, missing: 1),
        StrandSpec(key: "TOAN-S02", name: "Đại số tổ hợp", actual: 2, required: 5, missing: 3),
        StrandSpec(key: "TOAN-S03", name: "Xác suất", actual: 1, required: 5, missing: 4),
        StrandSpec(key: "TOAN-S04", name: "Hàm số lượng giác và phương trình lượng giác", actual: 1, required: 5, missing: 4),
        StrandSpec(key: "TOAN-S05", name: "Giới hạn. Hàm số liên tục", actual: 1, required: 5, missing: 4),
        StrandSpec(key: "TOAN-S06", name: "Các số đặc trưng đo xu thế trung tâm cho mẫu số liệu ghép nhóm", actual: 1, required: 5, missing: 4),
        StrandSpec(key: "TOAN-S07", name: "Hàm số mũ và hàm số lôgarit", actual: 1, required: 5, missing: 4),
        StrandSpec(key: "TOAN-S08", name: "Đạo hàm", actual: 1, required: 5, missing: 4),
        StrandSpec(key: "TOAN-S09", name: "Đường thẳng, mặt phẳng. Quan hệ song song trong không gian", actual: 2, required: 5, missing: 3),
        StrandSpec(key: "TOAN-S10", name: "Quan hệ vuông góc trong không gian", actual: 2, required: 5, missing: 3),
        StrandSpec(key: "TOAN-S11", name: "Ứng dụng đạo hàm để khảo sát hàm số", actual: 3, required: 5, missing: 2),
        StrandSpec(key: "TOAN-S12", name: "Nguyên hàm, tích phân và ứng dụng", actual: 3, required: 5, missing: 2),
        StrandSpec(key: "TOAN-S13", name: "Một số yếu tố xác suất", actual: 1, required: 5, missing: 4),
        StrandSpec(key: "TOAN-S14", name: "Tọa độ của véc-tơ trong không gian", actual: 1, required: 5, missing: 4),
        StrandSpec(key: "TOAN-S15", name: "Phương trình mặt phẳng, đường thẳng, mặt cầu trong không gian Oxyz", actual: 3, required: 5, missing: 2),
        StrandSpec(key: "TOAN-S16", name: "Hình nón, trụ , cầu", actual: 1, required: 5, missing: 4)
    ]

    static let litStrands: [StrandSpec] = [
        StrandSpec(key: "VAN-S01", name: "Tiếng Việt", actual: 2, required: 5, missing: 3)
    ]

    static let physStrands: [StrandSpec] = [
        StrandSpec(key: "LI-S01", name: "Vật lí nhiệt", actual: 3, required: 5, missing: 2),
        StrandSpec(key: "LI-S02", name: "Vật lí hạt nhân", actual: 1, required: 5, missing: 4),
        StrandSpec(key: "LI-S03", name: "Sóng", actual: 2, required: 5, missing: 3),
        StrandSpec(key: "LI-S04", name: "Dòng điện. Mạch điện", actual: 3, required: 5, missing: 2),
        StrandSpec(key: "LI-S05", name: "Động học", actual: 3, required: 5, missing: 2),
        StrandSpec(key: "LI-S06", name: "Động lực học", actual: 1, required: 5, missing: 4),
        StrandSpec(key: "LI-S07", name: "Công, năng lượng, công suất", actual: 1, required: 5, missing: 4)
    ]

    static let chemStrands: [StrandSpec] = [
        StrandSpec(key: "HOA-S01", name: "Nguyên tố nhóm IA và IIA", actual: 2, required: 5, missing: 3),
        StrandSpec(key: "HOA-S02", name: "Đại cương về hoá học hữu cơ", actual: 1, required: 5, missing: 4),
        StrandSpec(key: "HOA-S03", name: "Bài tập tổng hợp chủ đề Hydrocarbon", actual: 1, required: 5, missing: 4)
    ]

    static let bioStrands: [StrandSpec] = [
        StrandSpec(key: "SINH-S01", name: "Di truyền Nhiễm sắc thể", actual: 3, required: 5, missing: 2),
        StrandSpec(key: "SINH-S02", name: "Quần xã sinh vật và hệ sinh thái", actual: 2, required: 5, missing: 3),
        StrandSpec(key: "SINH-S03", name: "Trao đổi chất và chuyển hoá năng lượng", actual: 1, required: 5, missing: 4),
        StrandSpec(key: "SINH-S04", name: "Phân bào", actual: 2, required: 5, missing: 3)
    ]

    static func wholeExamFiveSubjectsModel(range: AnalysisRange = .d90) throws -> PracticeAnalysisModel {
        let subjects: [[String: Any]] = [
            subjectRowDict(
                id: mathSubjectId,
                code: "TOAN",
                nameVi: "Toán học",
                nameEn: "Mathematics",
                attemptCount: 1,
                sampleQuestions: 40,
                requiredQuestions: 45,
                sampleAttempts: 1,
                requiredAttempts: 3,
                missingQuestions: 5,
                missingAttempts: 2,
                correctCount: 28,
                strands: mathSixteenStrands
            ),
            subjectRowDict(
                id: litSubjectId,
                code: "VAN",
                nameVi: "Ngữ văn",
                nameEn: "Literature",
                attemptCount: 1,
                sampleQuestions: 20,
                requiredQuestions: 45,
                sampleAttempts: 1,
                requiredAttempts: 3,
                missingQuestions: 25,
                missingAttempts: 2,
                correctCount: 13,
                strands: litStrands
            ),
            subjectRowDict(
                id: physSubjectId,
                code: "LI",
                nameVi: "Vật lí",
                nameEn: "Physics",
                attemptCount: 1,
                sampleQuestions: 14,
                requiredQuestions: 45,
                sampleAttempts: 1,
                requiredAttempts: 3,
                missingQuestions: 31,
                missingAttempts: 2,
                correctCount: 9,
                strands: physStrands
            ),
            subjectRowDict(
                id: chemSubjectId,
                code: "HOA",
                nameVi: "Hoá học",
                nameEn: "Chemistry",
                attemptCount: 1,
                sampleQuestions: 13,
                requiredQuestions: 45,
                sampleAttempts: 1,
                requiredAttempts: 3,
                missingQuestions: 32,
                missingAttempts: 2,
                correctCount: 8,
                strands: chemStrands
            ),
            subjectRowDict(
                id: bioSubjectId,
                code: "SINH",
                nameVi: "Sinh học",
                nameEn: "Biology",
                attemptCount: 1,
                sampleQuestions: 13,
                requiredQuestions: 45,
                sampleAttempts: 1,
                requiredAttempts: 3,
                missingQuestions: 32,
                missingAttempts: 2,
                correctCount: 9,
                strands: bioStrands
            )
        ]

        let root: [String: Any] = [
            "analysisRunId": "01a25f23-0001-7000-8000-000000000001",
            "ruleVersion": 2,
            "computedAt": "2026-12-10T04:00:00Z",
            "rangeFrom": "2026-09-11T17:00:00Z",
            "filters": [
                "selectedKindCode": "HSA",
                "selectedRange": range.rawValue,
                "availableKinds": [hsaKindDict()],
                "availableSubjects": fiveSubjectOptions()
            ],
            "summary": [
                "attemptCount": 1,
                "countableCount": 100,
                "answeredCount": 100,
                "correctCount": 67,
                "partialCount": 0,
                "wrongCount": 33,
                "blankCount": 0,
                "completionRate": 1.0,
                "accuracyRate": 0.67
            ],
            "crossSubjectPriorityEnabled": false,
            "focusItems": [],
            "strengthItems": [],
            "progress": [
                progressPointDict(
                    attemptId: "01a25f23-0001-7000-a000-000000000001",
                    examName: "HSA toàn bài · Đề 01",
                    scope: "FULL",
                    answered: 100,
                    correct: 67
                )
            ],
            "fullExamScores": [],
            "subjectStats": subjects,
            "topicStats": [],
            "notices": [
                ["code": "NOT_ENOUGH_DATA", "params": ["eligibleSubjectCount": 0]]
            ],
            "examLevel": [
                "level": ["code": "NOT_ENOUGH"],
                "missingSubjects": [
                    ["subjectItemId": mathSubjectId, "code": "TOAN", "nameVi": "Toán học", "nameEn": "Mathematics", "reason": "NOT_ENOUGH"],
                    ["subjectItemId": litSubjectId, "code": "VAN", "nameVi": "Ngữ văn", "nameEn": "Literature", "reason": "NOT_ENOUGH"],
                    ["subjectItemId": physSubjectId, "code": "LI", "nameVi": "Vật lí", "nameEn": "Physics", "reason": "NOT_ENOUGH"],
                    ["subjectItemId": chemSubjectId, "code": "HOA", "nameVi": "Hoá học", "nameEn": "Chemistry", "reason": "NOT_ENOUGH"],
                    ["subjectItemId": bioSubjectId, "code": "SINH", "nameVi": "Sinh học", "nameEn": "Biology", "reason": "NOT_ENOUGH"]
                ]
            ],
            "stability": ["code": "NOT_ENOUGH", "attemptCount": 1],
            "trend": ["code": "NOT_ENOUGH", "attemptCount": 1]
        ]
        return try decodeModel(root)
    }

    static func mathSubjectSixteenStrandsModel(range: AnalysisRange = .d90) throws -> PracticeAnalysisModel {
        let mathLabel = labelDict(
            sampleQuestions: 40,
            requiredQuestions: 45,
            sampleAttempts: 1,
            requiredAttempts: 3,
            missingQuestions: 5,
            missingAttempts: 2,
            strands: mathSixteenStrands
        )
        let mathPlan = fillGapPlanDict(
            missingQuestions: 5,
            missingAttempts: 2,
            strands: mathSixteenStrands
        )

        let root: [String: Any] = [
            "analysisRunId": "01a25f23-0002-7000-8000-000000000002",
            "ruleVersion": 2,
            "computedAt": "2026-12-10T04:00:00Z",
            "rangeFrom": "2026-09-11T17:00:00Z",
            "filters": [
                "selectedKindCode": "HSA",
                "selectedSubjectItemId": mathSubjectId,
                "selectedRange": range.rawValue,
                "availableKinds": [hsaKindDict()],
                "availableSubjects": fiveSubjectOptions()
            ],
            "summary": [
                "attemptCount": 1,
                "countableCount": 40,
                "answeredCount": 40,
                "correctCount": 28,
                "partialCount": 0,
                "wrongCount": 12,
                "blankCount": 0,
                "completionRate": 1.0,
                "accuracyRate": 0.7
            ],
            "scopeLabel": mathLabel,
            "crossSubjectPriorityEnabled": false,
            "focusItems": [],
            "strengthItems": [],
            "progress": [
                progressPointDict(
                    attemptId: "01a25f23-0002-7000-a000-000000000001",
                    examName: "HSA toàn bài · Đề 01",
                    scope: "FULL",
                    answered: 40,
                    correct: 28
                )
            ],
            "fullExamScores": [],
            "subjectStats": [
                subjectRowDict(
                    id: mathSubjectId,
                    code: "TOAN",
                    nameVi: "Toán học",
                    nameEn: "Mathematics",
                    attemptCount: 1,
                    sampleQuestions: 40,
                    requiredQuestions: 45,
                    sampleAttempts: 1,
                    requiredAttempts: 3,
                    missingQuestions: 5,
                    missingAttempts: 2,
                    correctCount: 28,
                    strands: mathSixteenStrands
                )
            ],
            "topicStats": [
                [
                    "topicItemId": "00000000-0000-7000-8300-000000000901",
                    "topicCode": "BAI-XS",
                    "topicNameVi": "Xác suất",
                    "topicNameEn": "Probability",
                    "attemptCount": 1,
                    "countableCount": 10,
                    "answeredCount": 10,
                    "correctCount": 7,
                    "partialCount": 0,
                    "wrongCount": 3,
                    "blankCount": 0,
                    "completionRate": 1.0,
                    "accuracyRate": 0.7,
                    "sampleQuestionCount": 10,
                    "sampleAttemptCount": 1,
                    "label": labelDict(
                        sampleQuestions: 10,
                        requiredQuestions: 25,
                        sampleAttempts: 1,
                        requiredAttempts: 2,
                        missingQuestions: 15,
                        missingAttempts: 1,
                        strands: []
                    ),
                    "basisItems": [],
                    "level": ["code": "NOT_ENOUGH"],
                    "practicePlan": fillGapPlanDict(missingQuestions: 15, missingAttempts: 1, strands: [])
                ]
            ],
            "notices": [
                ["code": "NOT_ENOUGH_DATA", "params": ["eligibleSubjectCount": 0]]
            ],
            "level": ["code": "NOT_ENOUGH"],
            "stability": ["code": "NOT_ENOUGH", "attemptCount": 1],
            "trend": ["code": "NOT_ENOUGH", "attemptCount": 1],
            "practicePlan": mathPlan
        ]
        return try decodeModel(root)
    }

    static func wholeExamSingleMissingStrandModel() throws -> PracticeAnalysisModel {
        let geoStrand = [StrandSpec(key: "GEO", name: "Hình học", actual: 3, required: 5, missing: 2)]
        let root: [String: Any] = [
            "analysisRunId": "01a25f23-0003-7000-8000-000000000003",
            "ruleVersion": 2,
            "computedAt": "2026-12-10T04:00:00Z",
            "rangeFrom": "2026-09-11T17:00:00Z",
            "filters": [
                "selectedKindCode": "HSA",
                "selectedRange": "D90",
                "availableKinds": [hsaKindDict()],
                "availableSubjects": [fiveSubjectOptions()[0]]
            ],
            "summary": [
                "attemptCount": 3,
                "countableCount": 45,
                "answeredCount": 45,
                "correctCount": 30,
                "partialCount": 0,
                "wrongCount": 15,
                "blankCount": 0,
                "completionRate": 1.0,
                "accuracyRate": 0.6666666666666666
            ],
            "crossSubjectPriorityEnabled": false,
            "focusItems": [],
            "strengthItems": [],
            "progress": [
                progressPointDict(
                    attemptId: "01a25f23-0003-7000-a000-000000000001",
                    examName: "HSA Toán học · Đề 01",
                    scope: "SUBJECT",
                    answered: 45,
                    correct: 30
                )
            ],
            "fullExamScores": [],
            "subjectStats": [
                subjectRowDict(
                    id: mathSubjectId,
                    code: "TOAN",
                    nameVi: "Toán học",
                    nameEn: "Mathematics",
                    attemptCount: 3,
                    sampleQuestions: 45,
                    requiredQuestions: 45,
                    sampleAttempts: 3,
                    requiredAttempts: 3,
                    missingQuestions: 0,
                    missingAttempts: 0,
                    correctCount: 30,
                    strands: geoStrand
                )
            ],
            "topicStats": [],
            "notices": [
                ["code": "NOT_ENOUGH_DATA", "params": ["eligibleSubjectCount": 0]]
            ],
            "examLevel": [
                "level": ["code": "NOT_ENOUGH"],
                "missingSubjects": [
                    ["subjectItemId": mathSubjectId, "code": "TOAN", "nameVi": "Toán học", "nameEn": "Mathematics", "reason": "NOT_ENOUGH"]
                ]
            ],
            "stability": ["code": "NOT_ENOUGH", "attemptCount": 1],
            "trend": ["code": "NOT_ENOUGH", "attemptCount": 1]
        ]
        return try decodeModel(root)
    }

    private static func hsaKindDict() -> [String: Any] {
        [
            "code": "HSA",
            "nameVi": "Đánh giá năng lực ĐHQG Hà Nội (HSA)",
            "nameEn": "VNU Hanoi Competency Assessment (HSA)",
            "latestFinishedAt": "2026-12-10T03:00:00Z"
        ]
    }

    private static func fiveSubjectOptions() -> [[String: Any]] {
        [
            ["subjectItemId": mathSubjectId, "code": "TOAN", "nameVi": "Toán học", "nameEn": "Mathematics"],
            ["subjectItemId": litSubjectId, "code": "VAN", "nameVi": "Ngữ văn", "nameEn": "Literature"],
            ["subjectItemId": physSubjectId, "code": "LI", "nameVi": "Vật lí", "nameEn": "Physics"],
            ["subjectItemId": chemSubjectId, "code": "HOA", "nameVi": "Hoá học", "nameEn": "Chemistry"],
            ["subjectItemId": bioSubjectId, "code": "SINH", "nameVi": "Sinh học", "nameEn": "Biology"]
        ]
    }

    private static func labelDict(
        sampleQuestions: Int,
        requiredQuestions: Int,
        sampleAttempts: Int,
        requiredAttempts: Int,
        missingQuestions: Int,
        missingAttempts: Int,
        strands: [StrandSpec],
        coverageUnknown: Bool = false
    ) -> [String: Any] {
        [
            "code": "NOT_ENOUGH",
            "sampleQuestions": sampleQuestions,
            "requiredQuestions": requiredQuestions,
            "sampleAttempts": sampleAttempts,
            "requiredAttempts": requiredAttempts,
            "missingQuestions": missingQuestions,
            "missingAttempts": missingAttempts,
            "missingStrands": strands.map { strand in
                [
                    "strandKey": strand.key,
                    "name": strand.name,
                    "actualCount": strand.actual,
                    "requiredCount": strand.required,
                    "missingCount": strand.missing
                ]
            },
            "coverageUnknown": coverageUnknown
        ]
    }

    private static func fillGapPlanDict(
        missingQuestions: Int,
        missingAttempts: Int,
        strands: [StrandSpec],
        coverageUnknown: Bool = false
    ) -> [String: Any] {
        var plan: [String: Any] = [
            "kind": "FILL_GAP",
            "coverageUnknown": coverageUnknown
        ]
        if missingQuestions > 0 {
            plan["missingQuestions"] = missingQuestions
        }
        if missingAttempts > 0 {
            plan["missingAttempts"] = missingAttempts
        }
        if !strands.isEmpty {
            plan["missingStrands"] = strands.map { strand in
                [
                    "strandKey": strand.key,
                    "name": strand.name,
                    "missingCount": strand.missing
                ]
            }
        }
        return plan
    }

    private static func subjectRowDict(
        id: String,
        code: String,
        nameVi: String,
        nameEn: String,
        attemptCount: Int,
        sampleQuestions: Int,
        requiredQuestions: Int,
        sampleAttempts: Int,
        requiredAttempts: Int,
        missingQuestions: Int,
        missingAttempts: Int,
        correctCount: Int,
        strands: [StrandSpec]
    ) -> [String: Any] {
        [
            "subjectItemId": id,
            "subjectCode": code,
            "subjectNameVi": nameVi,
            "subjectNameEn": nameEn,
            "mandatory": true,
            "practiceStatus": "NOT_ENOUGH_SAMPLE",
            "attemptCount": attemptCount,
            "countableCount": sampleQuestions,
            "answeredCount": sampleQuestions,
            "correctCount": correctCount,
            "partialCount": 0,
            "wrongCount": max(0, sampleQuestions - correctCount),
            "blankCount": 0,
            "completionRate": sampleQuestions > 0 ? 1.0 : 0.0,
            "accuracyRate": sampleQuestions > 0 ? Double(correctCount) / Double(sampleQuestions) : 0.0,
            "sampleQuestionCount": sampleQuestions,
            "sampleAttemptCount": sampleAttempts,
            "label": labelDict(
                sampleQuestions: sampleQuestions,
                requiredQuestions: requiredQuestions,
                sampleAttempts: sampleAttempts,
                requiredAttempts: requiredAttempts,
                missingQuestions: missingQuestions,
                missingAttempts: missingAttempts,
                strands: strands
            ),
            "strands": [],
            "level": ["code": "NOT_ENOUGH"],
            "practicePlan": fillGapPlanDict(
                missingQuestions: missingQuestions,
                missingAttempts: missingAttempts,
                strands: strands
            )
        ]
    }

    private static func progressPointDict(
        attemptId: String,
        examName: String,
        scope: String,
        answered: Int,
        correct: Int
    ) -> [String: Any] {
        [
            "attemptId": attemptId,
            "examId": "01a25f23-0000-7000-d000-000000000001",
            "examName": examName,
            "attemptScope": scope,
            "finishedAt": "2026-12-10T03:00:00Z",
            "countableCount": answered,
            "answeredCount": answered,
            "correctCount": correct,
            "partialCount": 0,
            "wrongCount": max(0, answered - correct),
            "blankCount": 0,
            "completionRate": 1.0,
            "accuracyRate": answered > 0 ? Double(correct) / Double(answered) : 0.0,
            "noAnsweredItems": answered == 0,
            "milestones": [],
            "topicMilestones": []
        ]
    }

    private static func decodeModel(_ root: [String: Any]) throws -> PracticeAnalysisModel {
        let data = try JSONSerialization.data(withJSONObject: root)
        return try JSONDecoder().decode(PracticeAnalysisModel.self, from: data)
    }
}
