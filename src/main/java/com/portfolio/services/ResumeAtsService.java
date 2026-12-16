package com.portfolio.services;

import com.portfolio.ats.AtsReport;
import com.portfolio.exceptions.GenericException;
import org.springframework.web.multipart.MultipartFile;

public interface ResumeAtsService {

    /** Scores one of the caller's saved resumes. */
    AtsReport scoreSavedResume(Long profileId, Long resumeId, String jobDescription) throws GenericException;

    /** Scores a PDF without saving it. */
    AtsReport scoreUpload(MultipartFile file, String jobDescription) throws GenericException;
}
