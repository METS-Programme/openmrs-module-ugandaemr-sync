/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 * <p>
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.ugandaemrsync.api.impl;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.parser.IParser;
import org.apache.commons.lang.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.codehaus.jackson.JsonNode;
import org.codehaus.jackson.map.ObjectMapper;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.Observation;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.openmrs.Encounter;
import org.openmrs.EncounterType;
import org.openmrs.EncounterRole;
import org.openmrs.Concept;
import org.openmrs.ConceptDatatype;
import org.openmrs.ConceptSource;
import org.openmrs.Obs;
import org.openmrs.Order;
import org.openmrs.Drug;
import org.openmrs.DrugOrder;
import org.openmrs.OrderType;
import org.openmrs.Patient;
import org.openmrs.PatientIdentifierType;
import org.openmrs.PatientIdentifier;
import org.openmrs.PersonName;
import org.openmrs.PersonAttribute;
import org.openmrs.PersonAddress;
import org.openmrs.Provider;
import org.openmrs.ConceptReferenceTerm;
import org.openmrs.Person;
import org.openmrs.ProviderAttributeType;
import org.openmrs.ProviderAttribute;
import org.openmrs.ConceptMap;
import org.openmrs.TestOrder;
import org.openmrs.Location;
import org.openmrs.CareSetting;
import org.openmrs.api.APIException;
import org.openmrs.api.ConceptService;
import org.openmrs.api.ObsService;
import org.openmrs.api.PatientService;
import org.openmrs.api.OrderService;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.ServiceContext;
import org.openmrs.api.impl.BaseOpenmrsService;
import org.openmrs.module.fhir2.model.FhirConceptSource;
import org.openmrs.module.stockmanagement.api.StockManagementService;
import org.openmrs.module.stockmanagement.api.dto.*;
import org.openmrs.module.stockmanagement.api.model.*;
import org.openmrs.module.fhir2.api.FhirConceptSourceService;
import org.openmrs.module.idgen.IdentifierSource;
import org.openmrs.module.idgen.service.IdentifierSourceService;
import org.openmrs.module.ugandaemrsync.api.UgandaEMRHttpURLConnection;
import org.openmrs.module.ugandaemrsync.api.UgandaEMRSyncService;
import org.openmrs.module.ugandaemrsync.dto.EncounterCompletionResult;
import org.openmrs.module.ugandaemrsync.api.dao.UgandaEMRSyncDao;
import org.openmrs.module.ugandaemrsync.dto.mapper.Identifier;
import org.openmrs.module.ugandaemrsync.model.SyncFhirProfile;
import org.openmrs.module.ugandaemrsync.model.SyncFhirResource;
import org.openmrs.module.ugandaemrsync.model.SyncFhirProfileLog;
import org.openmrs.module.ugandaemrsync.model.SyncFhirCase;
import org.openmrs.module.ugandaemrsync.model.SyncTask;
import org.openmrs.module.ugandaemrsync.model.SyncTaskType;
import org.openmrs.module.ugandaemrsync.model.ViralLoadUploadResult;
import org.openmrs.module.ugandaemrsync.server.SyncFHIRRecord;
import org.openmrs.module.ugandaemrsync.server.SyncGlobalProperties;
import org.openmrs.module.ugandaemrsync.util.UgandaEMRSyncUtil;
import org.openmrs.parameter.OrderSearchCriteria;
import org.openmrs.parameter.EncounterSearchCriteria;
import org.openmrs.scheduler.TaskDefinition;
import org.openmrs.util.OpenmrsUtil;
import org.springframework.context.ApplicationContext;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.File;
import java.io.FileReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.net.URI;
import java.text.DateFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.stream.Collectors;

import org.openmrs.module.ugandaemrsync.exception.UgandaEMRSyncException;
import org.openmrs.module.ugandaemrsync.util.SyncLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.openmrs.module.ugandaemrsync.UgandaEMRSyncConfig.GP_DHIS2_ORGANIZATION_UUID;
import static org.openmrs.module.ugandaemrsync.UgandaEMRSyncConfig.SYNC_METRIC_DATA;
import static org.openmrs.module.ugandaemrsync.UgandaEMRSyncConfig.PATIENT_ID_TYPE_UIC_UUID;
import static org.openmrs.module.ugandaemrsync.UgandaEMRSyncConfig.PATIENT_ID_TYPE_UIC_NAME;
import static org.openmrs.module.ugandaemrsync.UgandaEMRSyncConfig.PATIENT_ID_TYPE_NIN_NAME;
import static org.openmrs.module.ugandaemrsync.server.SyncConstant.*;

public class UgandaEMRSyncServiceImpl extends BaseOpenmrsService implements UgandaEMRSyncService {

    UgandaEMRSyncDao dao;
    Log log = LogFactory.getLog(UgandaEMRSyncServiceImpl.class);
    private List<Object> unproccesedItems = new ArrayList<>();
    private List<Object> processedItems = new ArrayList<>();
    private final SyncLogger syncLogger = SyncLogger.getLogger(UgandaEMRSyncServiceImpl.class);

    private StockOperation stockOperation = null;

    private JSONArray productCatelogList;
    private List<SyncTask> eAFYATaskListForToday;


    /**
     * Injected in moduleApplicationContext.xml
     */
    public void setDao(UgandaEMRSyncDao dao) {
        this.dao = dao;
    }

    /**
     * @see UgandaEMRSyncService#getAllSyncTaskType()
     */
    @Override
    public List<SyncTaskType> getAllSyncTaskType() throws APIException {
        return dao.getAllSyncTaskType();
    }

    /**
     * @see UgandaEMRSyncService#getSyncTaskTypeByUUID(String)
     */
    @Override
    public SyncTaskType getSyncTaskTypeByUUID(String uuid) throws APIException {
        return dao.getSyncTaskTypeByUUID(uuid);
    }

    /**
     * @see UgandaEMRSyncService#saveSyncTaskType(SyncTaskType)
     */
    @Override
    public SyncTaskType saveSyncTaskType(SyncTaskType syncTaskType) throws APIException {
        if (syncTaskType.getCreator() == null) {
            syncTaskType.setCreator(Context.getUserService().getUser(1));
        }
        return dao.saveSyncTaskType(syncTaskType);
    }

    /**
     * @see UgandaEMRSyncService#getSyncTaskBySyncTaskId(String)
     */
    @Override
    public SyncTask getSyncTaskBySyncTaskId(String syncTaskId) throws APIException {
        return dao.getSyncTask(syncTaskId);
    }

    @Override
    public List<SyncTask> getSyncTasksBySyncTaskId(String syncTaskId) throws APIException {
        return dao.getSyncTasks(syncTaskId);
    }

    /**
     * @see UgandaEMRSyncService#getAllSyncTask()
     */
    @Override
    public List<SyncTask> getAllSyncTask() {
        return dao.getAllSyncTask();
    }


    /**
     * @see UgandaEMRSyncService#saveSyncTask(SyncTask)
     */
    @Override
    public SyncTask saveSyncTask(SyncTask syncTask) throws APIException {
        if (syncTask.getCreator() == null) {
            syncTask.setCreator(Context.getUserService().getUser(1));
        }
        return dao.saveSyncTask(syncTask);
    }


    /**
     * @see UgandaEMRSyncService#getIncompleteActionSyncTask(String)
     */
    @Override
    public List<SyncTask> getIncompleteActionSyncTask(String syncTaskTypeUuid) throws APIException {
        try {
            return dao.getIncompleteActionSyncTask(syncTaskTypeUuid);
        } catch (UgandaEMRSyncException e) {
            throw new APIException("Validation error in getIncompleteActionSyncTask: " + e.getMessage(), e);
        }
    }

    /**
     * @param query
     * @return
     */
    @Override
    public List getDatabaseRecord(String query) {
        return dao.getDatabaseRecord(query);
    }

    /**
     * @param columns
     * @param finalQuery
     * @return
     */
    @Override
    public List getFinalList(List<String> columns, String finalQuery) {
        return dao.getFinalResults(columns, finalQuery);
    }


    /**
     * @see UgandaEMRSyncService#addVLToEncounter(String, String, String, Encounter, Order)
     */
    public Encounter addVLToEncounter(String vlQualitative, String vlQuantitative, String vlDate, Encounter encounter, Order order) {
        if (!encounterHasVLDataAlreadySaved(encounter, order)) {
            Concept dateSampleTaken = Context.getConceptService().getConcept("163023");
            Concept viralLoadQualitative = Context.getConceptService().getConcept("1305");
            Concept viralLoadQuantitative = Context.getConceptService().getConcept("856");
            Concept viralLoadReturnDate = Context.getConceptService().getConcept("167944");
            Concept valueCoded = null;

            String dateFormat = getDateFormat(vlDate);

            String vlQualitativeString = vlQualitative.replaceAll("\"", "");

            if (vlQualitativeString.contains("Target Not Detected") || vlQualitativeString.contains("Not detected")) {
                valueCoded = Context.getConceptService().getConcept("1306");
            } else if (vlQualitativeString.contains("FAILED")) {
                valueCoded = Context.getConceptService().getConcept("1304");
            } else {
                valueCoded = Context.getConceptService().getConcept("1301");
            }
            Concept viralLOadTestGroupConcept = null;
            if (order != null) {
                viralLOadTestGroupConcept = order.getConcept();
            } else {
                viralLOadTestGroupConcept = Context.getConceptService().getConcept(165412);
            }

            // Creating Obs group and adding test Date
            Obs viralLoadTestGroupObs = createObs(encounter, order, viralLOadTestGroupConcept, null, null, null);
            Obs dateSampleTakenObs = createObs(encounter, order, dateSampleTaken, null, convertStringToDate(vlDate, "00:00:00", dateFormat), null);
            viralLoadTestGroupObs.addGroupMember(dateSampleTakenObs);

            Obs viralLoadQualitativeObs = null;
            Obs viralLoadQuantitativeObs = null;
            Obs viralLoadReturnDateObs = null;

            if (viralLoadQualitative != null && valueCoded != null) {
                viralLoadQualitativeObs = createObs(encounter, order, viralLoadQualitative, valueCoded, null, null);
                viralLoadTestGroupObs.addGroupMember(viralLoadQualitativeObs);
            }


            if (vlQuantitative != null) {
                Double quantitativeValue = 1.0;
                quantitativeValue = Double.valueOf(vlQuantitative);
                try {
                    quantitativeValue = Double.valueOf(vlQuantitative);
                } catch (Exception exception) {
                    log.error("failed to get quantitative value due to " + exception.getMessage() + " will be assigned 1 as the default value");
                }

                viralLoadQuantitativeObs = createObs(encounter, order, viralLoadQuantitative, null, null, Double.valueOf(vlQuantitative));
                viralLoadTestGroupObs.addGroupMember(viralLoadQuantitativeObs);
            }

            if (viralLoadQualitativeObs == null && viralLoadQuantitativeObs == null)
                return null;

            viralLoadReturnDateObs = createObs(encounter, order, viralLoadReturnDate, null, new Date(), null);

            viralLoadTestGroupObs.addGroupMember(viralLoadReturnDateObs);

            //Void Similar observation
            voidObsFound(encounter, dateSampleTaken);
            voidObsFound(encounter, viralLoadQualitative);
            voidObsFound(encounter, viralLoadQuantitative);
            voidObsFound(encounter, viralLoadReturnDate);

            encounter.addObs(viralLoadTestGroupObs);
            Context.getEncounterService().saveEncounter(encounter);

            return encounter;
        } else {
            if (order != null && order.isActive()) {
                closeOrderWithoutDuplication(order);
            }
            return encounter;
        }
    }

    /**
     * @see UgandaEMRSyncService#processViralLoadCSV(java.io.InputStream)
     */
    @Override
    public ViralLoadUploadResult processViralLoadCSV(java.io.InputStream csvInputStream) throws Exception {
        ViralLoadUploadResult result = new ViralLoadUploadResult();
        List<String> noEncounterFound = new ArrayList<>();
        List<String> noPatientFound = new ArrayList<>();
        List<String> patientResultNotReleased = new ArrayList<>();
        int processedCount = 0;
        int successCount = 0;

        String cvsSplitBy = ",";

        try (BufferedReader br = new BufferedReader(new InputStreamReader(csvInputStream))) {
            String line;
            List<String> lines = new ArrayList<>();

            while ((line = br.readLine()) != null) {
                lines.add(line);
            }

            if (lines.isEmpty()) {
                result.setSuccess(false);
                result.setErrorMessage("No data found in the CSV file");
                return result;
            }

            // Get encounter types for Lab Request encounters
            Collection<EncounterType> encounterTypes = getEcounterTypes(org.openmrs.module.ugandaemrsync.server.SyncConstant.LAB_REQUEST_ENCOUNTER_TYPE_UUID);

            // Validate facility from second row (first data row)
            if (lines.size() > 1) {
                String[] firstDataRow = lines.get(1).split(",");
                if (firstDataRow.length > org.openmrs.module.ugandaemrsync.server.SyncConstant.VL_FACILITY_DHIS2_ID_CELL_NO) {
                    String facilityDhis2Id = firstDataRow[org.openmrs.module.ugandaemrsync.server.SyncConstant.VL_FACILITY_DHIS2_ID_CELL_NO].replaceAll("\"", "");

                    if (!validateFacility(facilityDhis2Id)) {
                        result.setSuccess(false);
                        result.setHealthCenterNameValidator("Invalid Health Center DHIS2 UUID");
                        result.setErrorMessage("Health Center DHIS2 ID does not match the facility configured in EMR");
                        return result;
                    }

                    if (firstDataRow.length > org.openmrs.module.ugandaemrsync.server.SyncConstant.VL_FACILITY_NAME_CELL_NO) {
                        String facilityName = firstDataRow[org.openmrs.module.ugandaemrsync.server.SyncConstant.VL_FACILITY_NAME_CELL_NO].replaceAll("\"", "");
                        result.setHealthCenterNameValidator(facilityName);
                    }
                }
            }

            // Process each row
            for (int i = 0; i < lines.size(); i++) {
                String[] vlResult = lines.get(i).split(",");

                // Skip header row or malformed rows
                if (vlResult.length <= org.openmrs.module.ugandaemrsync.server.SyncConstant.VL_DATE_COLLECTION_CELL_NO) {
                    continue;
                }

                // Skip header row by date column value
                if (vlResult[org.openmrs.module.ugandaemrsync.server.SyncConstant.VL_DATE_COLLECTION_CELL_NO].replaceAll("\"", "").equals("date_collected")) {
                    continue;
                }

                try {
                    processedCount++;

                    // Extract data from CSV
                    String vlDate = vlResult[org.openmrs.module.ugandaemrsync.server.SyncConstant.VL_DATE_COLLECTION_CELL_NO].replaceAll("\"", "");
                    String patientARTNo = vlResult[org.openmrs.module.ugandaemrsync.server.SyncConstant.VL_PATIENT_ART_ID_CELL_NO].replaceAll("\"", "");
                    String vlQuantitative = vlResult[org.openmrs.module.ugandaemrsync.server.SyncConstant.VL_RESULTS_NUMERIC_CELL_NO].replaceAll("\"", "");
                    String vlQualitative = vlResult[org.openmrs.module.ugandaemrsync.server.SyncConstant.VL_RESULTS_ALHPA_NUMERIC_CELL_NO].replaceAll("\"", "");

                    // Parse date and create search range
                    String dateFormat = "yyyy-MM-dd HH:mm:ss";
                    SimpleDateFormat formatter = new SimpleDateFormat(getDateFormat(vlDate));
                    SimpleDateFormat format = new SimpleDateFormat(dateFormat);

                    Date collectionDate = formatter.parse(vlDate);
                    Date endDate = format.parse(new SimpleDateFormat("yyyy-MM-dd").format(collectionDate) + " 23:59:59");
                    Date startDate = format.parse(new SimpleDateFormat("yyyy-MM-dd").format(collectionDate) + " 00:00:00");

                    // Find patient
                    Patient patient = getPatientByPatientIdentifier(patientARTNo);

                    if (patient == null) {
                        noPatientFound.add(patientARTNo);
                        continue;
                    }

                    // Find encounters
                    EncounterSearchCriteria criteria = new EncounterSearchCriteria(
                        patient, null, startDate, endDate, null, null,
                        encounterTypes, null, null, null, false
                    );

                    List<Encounter> encounters = Context.getEncounterService().getEncounters(criteria);

                    if (encounters.isEmpty()) {
                        noEncounterFound.add(patientARTNo);
                        continue;
                    }

                    // Find viral load order
                    Encounter encounter = encounters.get(0);
                    Order viralLoadOrder = null;

                    try {
                        for (Order order : encounter.getOrders()) {
                            if (order.getConcept().getConceptId() == 165412 &&
                                order.isActive() &&
                                order.getInstructions() != null &&
                                order.getInstructions().equals("REFER TO CPHL")) {
                                viralLoadOrder = order;
                                break;
                            }
                        }
                    } catch (Exception e) {
                        log.error("Error while searching for viral load order", e);
                    }

                    // Add viral load result to encounter
                    addVLToEncounter(vlQualitative, vlQuantitative, vlDate, encounter, viralLoadOrder);
                    successCount++;

                } catch (Exception e) {
                    log.error("Failed to process viral load result at row " + (i + 1), e);
                    // Continue processing other rows
                }
            }

            // Set result
            result.setSuccess(true);
            result.setProcessedCount(processedCount);
            result.setSuccessCount(successCount);
            result.setNoEncounterFound(noEncounterFound);
            result.setNoPatientFound(noPatientFound);
            result.setPatientResultNotReleased(patientResultNotReleased);
            result.setErrorMessage("Successfully processed viral load results");

        } catch (Exception e) {
            log.error("Failed to read CSV file", e);
            result.setSuccess(false);
            result.setErrorMessage("Failed to process CSV file: " + e.getMessage());
            throw e;
        }

        return result;
    }

    /**
     * @see UgandaEMRSyncService#validateCSVFormat(InputStream)
     */
    @Override
    public List<String> validateCSVFormat(java.io.InputStream csvInputStream) throws Exception {
        List<String> errors = new ArrayList<>();

        try (BufferedReader br = new BufferedReader(new InputStreamReader(csvInputStream))) {
            String line;
            int lineNumber = 0;
            int minColumns = 6;

            while ((line = br.readLine()) != null) {
                lineNumber++;
                String[] columns = line.split(",");

                if (lineNumber == 1) {
                    // Validate header row
                    if (columns.length < minColumns) {
                        errors.add("CSV file must have at least " + minColumns + " columns");
                    }
                } else if (lineNumber == 2 && columns.length < minColumns) {
                    // Validate first data row
                    errors.add("Data rows must have at least " + minColumns + " columns");
                }

                // Check first few rows only
                if (lineNumber > 5) break;
            }

            if (lineNumber == 0) {
                errors.add("CSV file is empty");
            }

        } catch (Exception e) {
            errors.add("Failed to parse CSV file: " + e.getMessage());
        }

        return errors;
    }

    /**
     * @see UgandaEMRSyncService#addEIDToEncounter(String, Encounter, Order)
     */
    public Encounter addEIDToEncounter(String vlQualitative, Encounter encounter, Order order) {
        if (encounter == null) {
            return null;
        }

        // If already saved, just discontinue the order (if applicable) and return
        if (encounterHasVLDataAlreadySaved(encounter, order)) {
            discontinueOrderIfActive(order);
            return encounter;
        }

        // Concepts
        Concept testResultConcept = Context.getConceptService().getConcept(844);     // EID result concept
        Concept returnDateConcept = Context.getConceptService().getConcept(167944);  // return date concept

        // Normalize incoming result string
        String result = (vlQualitative == null) ? "" : vlQualitative.replace("\"", "").trim().toUpperCase();

        Concept valueCoded = null;
        if ("POSITIVE".equals(result)) {
            valueCoded = Context.getConceptService().getConcept(703);
        } else if ("NEGATIVE".equals(result)) {
            valueCoded = Context.getConceptService().getConcept(664);
        } else {
            // Unknown/unhandled result -> don't save anything
            return null;
        }

        // Void similar observations before adding new ones
        voidObsFound(encounter, testResultConcept);
        voidObsFound(encounter, returnDateConcept);

        Obs testResultObs = createObs(encounter, order, testResultConcept, valueCoded, null, null);
        Obs returnDateObs = createObs(encounter, order, returnDateConcept, null, new Date(), null);

        encounter.addObs(testResultObs);
        encounter.addObs(returnDateObs);

        return Context.getEncounterService().saveEncounter(encounter);
    }

    /**
     * Discontinues an active laboratory order.
     *
     * @param order order to discontinue
     */
    private void discontinueOrderIfActive(Order order) {
        if (order != null && order.isActive()) {
            closeOrderWithoutDuplication(order);
        }
    }


    public String getDateFormat(String date) {
        String dateFormat = "";
        if (date.contains("-")) {
            dateFormat = "yyyy-MM-dd";
        } else if (date.contains("/")) {
            dateFormat = "dd/MM/yyyy";
        }
        return dateFormat;
    }


    /**
     * @see UgandaEMRSyncService#getPatientByPatientIdentifier(String)
     */
    public Patient getPatientByPatientIdentifier(String patientIdentifier) {
        try {
            return Context.getPatientService().getPatientIdentifiers(patientIdentifier, null, null, null, null).get(0).getPatient();
        } catch (Exception e) {
            return null;
        }
    }


    /**
     * @see UgandaEMRSyncService#validateFacility(String)
     */
    public boolean validateFacility(String facilityDHIS2UUID) {
        try {
            String globalProperty = Context.getAdministrationService().getGlobalProperty(GP_DHIS2_ORGANIZATION_UUID);
            return facilityDHIS2UUID.contentEquals(globalProperty);
        } catch (Exception e) {
            log.error("Failed to validate facility uuid", e);
            return false;
        }

    }

    public Collection<EncounterType> getEcounterTypes(String encounterTypesUUID) {
        Collection<EncounterType> encounterTypes = new ArrayList<>();
        encounterTypes.add(Context.getEncounterService().getEncounterTypeByUuid(encounterTypesUUID));
        return encounterTypes;
    }

    /**
     * Appends a time to a date
     *
     * @param dateString the date in string which will be
     * @param time
     * @param dateFormat
     * @return
     */
    public Date convertStringToDate(String dateString, String time, String dateFormat) {

        DateFormat format = new SimpleDateFormat(dateFormat, Locale.ENGLISH);
        Date date = null;
        SimpleDateFormat formatter = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss");

        SimpleDateFormat formatterExt = new SimpleDateFormat("dd/MM/yyyy");

        try {
            date = format.parse(dateString);
            if (date != null && time != "") {
                date = formatter.parse(formatterExt.format(date) + " " + time);

            }
        } catch (ParseException e) {
            log.error("failed to convert date to string", e);
        }

        return date;
    }


    /**
     * This Method is used to generate an observation.
     *
     * @param encounter     the encounter which is has to be assigned to the observation
     * @param order         the order which has to be assigned to the observation
     * @param concept       the concept which is the question to the observation
     * @param valueCoded    concept which may be the answer to the question
     * @param valueDatetime the value date which may be the answer to the question.
     * @param valueNumeric  a numeric value which may be assigned to
     * @return
     */
    private Obs createObs(Encounter encounter, Order order, Concept concept, Concept valueCoded, Date valueDatetime, Double valueNumeric) {
        Obs newObs = new Obs();
        newObs.setConcept(concept);
        newObs.setValueCoded(valueCoded);
        newObs.setValueNumeric(valueNumeric);
        newObs.setValueDatetime(valueDatetime);
        newObs.setCreator(encounter.getCreator());
        newObs.setDateCreated(encounter.getDateCreated());
        newObs.setEncounter(encounter);
        newObs.setOrder(order);
        newObs.setPerson(encounter.getPatient());
        return newObs;
    }

    /**
     * This method is used to void any observation that is similar to what is being added
     *
     * @param encounter the encounter for the observation that will be voided
     * @param concept   the concept for the encounter that will be voided
     */
    private void voidObsFound(Encounter encounter, Concept concept) {
        ObsService obsService = Context.getObsService();
        List<Obs> obsListToVoid = obsService.getObservationsByPersonAndConcept(encounter.getPatient(), concept);
        for (Obs obsToVoid : obsListToVoid) {
            if (obsToVoid.getEncounter() == encounter) {
                obsService.voidObs(obsToVoid, "Observation has been replaced or updated.");
            }
        }
    }

    /**
     * /**
     *
     * @see UgandaEMRSyncService#getHealthCenterCode()
     */
    public String getHealthCenterCode() {
        SyncGlobalProperties syncGlobalProperties = new SyncGlobalProperties();
        return syncGlobalProperties.getGlobalProperty(GP_DHIS2_ORGANIZATION_UUID);
    }


    /**
     * @see UgandaEMRSyncService#getHealthCenterName()
     */
    public String getHealthCenterName() {
        SyncGlobalProperties syncGlobalProperties = new SyncGlobalProperties();
        return syncGlobalProperties.getGlobalProperty("aijar.healthCenterName");
    }

    /**
     * @see UgandaEMRSyncService#getPatientIdentifier(Patient, String)
     */
    public String getPatientIdentifier(Patient patient, String patientIdentifierTypeUUID) {
        if (patient == null || patient.getPatientId() == null || patientIdentifierTypeUUID == null) {
            return "";
        }

        // Split comma-separated UUIDs
        String[] uuids = patientIdentifierTypeUUID.split(",");

        // Validate UUIDs to avoid SQL injection
        String inClause = Arrays.stream(uuids).map(String::trim).filter(u -> u.matches("^[0-9a-fA-F\\-]{36}$")).map(u -> "'" + u + "'").collect(Collectors.joining(","));

        if (inClause.isEmpty()) {
            return "";
        }

        String sql = "select pi.identifier from patient_identifier pi inner join patient_identifier_type pit on (pi.identifier_type = pit.patient_identifier_type_id) where pit.uuid in (" + inClause + ") and pi.patient_id = " + patient.getPatientId() + " and pi.voided = 0 order by pi.preferred desc, pi.date_created desc limit 1";

        List<?> list = Context.getAdministrationService().executeSQL(sql, true);

        if (list == null || list.isEmpty() || list.get(0) == null) {
            return "";
        }

        Object result = list.get(0);
        if (result instanceof Object[]) {
            return ((Object[]) result)[0].toString().replace("[", "").replace("]", "");
        }

        return result.toString().replace("[", "").replace("]", "");
    }

    public boolean encounterHasVLDataAlreadySaved(Encounter encounter, Order order) {

        if (encounter != null && order == null) {
            Set<Obs> obs = encounter.getAllObs(false);
            return obs.stream().map(Obs::getConcept).collect(Collectors.toSet()).contains(Context.getConceptService().getConcept(165412));
        } else {
            return testOrderHasResults(order);
        }
    }


    public Properties getUgandaEMRProperties() {
        Properties properties = new Properties();
        String appDataDir = OpenmrsUtil.getApplicationDataDirectory();
        String facilityDHIS2ID = Context.getAdministrationService().getGlobalProperty(GP_DHIS2_ORGANIZATION_UUID);
        if (!appDataDir.endsWith(System.getProperty("file.separator")))
            appDataDir = appDataDir + System.getProperty("file.separator");
        String filePath = appDataDir + "ugandaemr-setting.properties";

        try {
            File newUgandaEMRSettingFile = new File(filePath);
            if (!newUgandaEMRSettingFile.exists()) {
                newUgandaEMRSettingFile.createNewFile();

                FileInputStream fileInputStream = new FileInputStream(filePath);
                if (facilityDHIS2ID != null && !facilityDHIS2ID.equalsIgnoreCase("")) {
                    properties.setProperty(GP_DHIS2_ORGANIZATION_UUID, facilityDHIS2ID);
                    properties.setProperty(SYNC_METRIC_DATA, "true");
                } else {
                    properties.setProperty(GP_DHIS2_ORGANIZATION_UUID, "");
                    properties.setProperty(SYNC_METRIC_DATA, "false");
                }
                properties.load(fileInputStream);

                properties.store(new FileOutputStream(filePath), null);


            } else {
                FileReader reader = new FileReader(filePath);
                properties.load(reader);
            }
        } catch (FileNotFoundException e) {
            log.error("ugandaemr-setting.properties file Not found", e);
        } catch (IOException e) {
            log.error(e);
        }
        return properties;

    }

    /**
     * @see UgandaEMRSyncService#saveSyncFhirProfile(SyncFhirProfile)
     */
    @Override
    public SyncFhirProfile saveSyncFhirProfile(SyncFhirProfile syncFhirProfile) {
        return dao.saveSyncFhirProfile(syncFhirProfile);
    }

    /**
     * @see UgandaEMRSyncService#purgeSyncFhirProfile(SyncFhirProfile)
     */
    @Override
    public void purgeSyncFhirProfile(SyncFhirProfile syncFhirProfile) {
        dao.purgeSyncFhirProfile(syncFhirProfile);
    }

    /**
     * @see UgandaEMRSyncService#getSyncFhirProfileById(Integer)
     */
    @Override
    public SyncFhirProfile getSyncFhirProfileById(Integer id) {
        return dao.getSyncFhirProfileById(id);
    }

    /**
     * @see UgandaEMRSyncService#getSyncFhirProfileByUUID(String)
     */
    @Override
    public SyncFhirProfile getSyncFhirProfileByUUID(String uuid) {
        return dao.getSyncFhirProfileByUUID(uuid);
    }


    /**
     * @see UgandaEMRSyncService#getSyncFhirProfileByScheduledTaskName(String)
     */
    @Override
    public SyncFhirProfile getSyncFhirProfileByScheduledTaskName(String scheduledTaskName) {

        TaskDefinition taskDefinition = Context.getSchedulerService().getTaskByName(scheduledTaskName);

        if (taskDefinition != null) {
            String syncFhirProfileUUID = taskDefinition.getProperty("syncFhirProfileUUID");
            SyncFhirProfile syncFhirProfile = getSyncFhirProfileByUUID(syncFhirProfileUUID);
            if (syncFhirProfile != null) {
                return syncFhirProfile;
            }
        }
        return null;
    }


    /**
     * @see UgandaEMRSyncService#saveFHIRResource(SyncFhirResource)
     */
    @Override
    public SyncFhirResource saveFHIRResource(SyncFhirResource syncFHIRResource) {
        return dao.saveSyncFHIRResource(syncFHIRResource);
    }


    /**
     * @see UgandaEMRSyncService#saveFHIRResource(SyncFhirResource)
     */
    @Override
    public List<SyncFhirResource> getSyncFHIRResourceBySyncFhirProfile(SyncFhirProfile syncFhirProfile, boolean includeSynced) {
        return dao.getSyncResourceBySyncFhirProfile(syncFhirProfile, includeSynced);
    }


    /**
     * @see UgandaEMRSyncService#getSyncFHIRResourceById(Integer)
     */
    @Override
    public SyncFhirResource getSyncFHIRResourceById(Integer id) {
        return dao.getSyncFHIRResourceById(id);
    }

    /**
     * @see UgandaEMRSyncService#markSyncFHIRResourceSynced(SyncFhirResource)
     */
    @Override
    public SyncFhirResource markSyncFHIRResourceSynced(SyncFhirResource syncFhirResources) {
        Date today = new Date();
        syncFhirResources.setSynced(true);
        syncFhirResources.setDateSynced(today);
        syncFhirResources.setExpiryDate(UgandaEMRSyncUtil.addDaysToDate(today, syncFhirResources.getGeneratorProfile().getDurationToKeepSyncedResources()));
        return dao.saveSyncFHIRResource(syncFhirResources);
    }

    /**
     * @see UgandaEMRSyncService#getExpiredSyncFHIRResources(Date)
     */
    @Override
    public List<SyncFhirResource> getExpiredSyncFHIRResources(Date date) {
        return dao.getExpiredSyncFHIRResources(date);
    }


    /**
     * @see UgandaEMRSyncService#getUnSyncedFHirResources(SyncFhirProfile)
     */
    @Override
    public List<SyncFhirResource> getUnSyncedFHirResources(SyncFhirProfile syncFhirProfile) {
        return dao.getUnSyncedFHirResources(syncFhirProfile);
    }


    /**
     * @see UgandaEMRSyncService#purgeExpiredFHIRResource(Date)
     */
    @Override
    public void purgeExpiredFHIRResource(Date date) {
        for (SyncFhirResource syncFHIRResource : getExpiredSyncFHIRResources(date)) {
            dao.purgeExpiredFHIRResource(syncFHIRResource);
        }
    }


    /**
     * @see UgandaEMRSyncService#saveSyncFhirProfileLog(SyncFhirProfileLog)
     */
    @Override
    public SyncFhirProfileLog saveSyncFhirProfileLog(SyncFhirProfileLog syncFhirProfileLog) {
        return dao.saveSyncFhirProfileLog(syncFhirProfileLog);
    }


    /**
     * @see UgandaEMRSyncService#getSyncFhirProfileLogByProfileAndResourceName(SyncFhirProfile, String)
     */
    @Override
    public List<SyncFhirProfileLog> getSyncFhirProfileLogByProfileAndResourceName(SyncFhirProfile syncFhirProfile, String resourceType) {
        return dao.getSyncFhirProfileLogByProfileAndResourceName(syncFhirProfile, resourceType);
    }


    /**
     * @see UgandaEMRSyncService#getLatestSyncFhirProfileLogByProfileAndResourceName(SyncFhirProfile, String)
     */
    @Override
    public SyncFhirProfileLog getLatestSyncFhirProfileLogByProfileAndResourceName(SyncFhirProfile syncFhirProfile, String resourceType) {

        List<SyncFhirProfileLog> syncFhirProfileLogs = getSyncFhirProfileLogByProfileAndResourceName(syncFhirProfile, resourceType);

        if (syncFhirProfileLogs.size() > 0)
            return syncFhirProfileLogs.get(0);
        else
            return null;
    }


    /**
     * @see UgandaEMRSyncService#getSyncFHIRCaseBySyncFhirProfileAndPatient(SyncFhirProfile, Patient, String)
     */
    @Override
    public SyncFhirCase getSyncFHIRCaseBySyncFhirProfileAndPatient(SyncFhirProfile syncFhirProfile, Patient patient, String caseIdentifier) {
        return dao.getSyncFHIRCaseBySyncFhirProfileAndPatient(syncFhirProfile, patient, caseIdentifier);
    }

    /**
     * @see UgandaEMRSyncService#saveSyncFHIRCase(SyncFhirCase)
     */
    @Override
    public SyncFhirCase saveSyncFHIRCase(SyncFhirCase syncFHIRCase) {
        return dao.saveSyncFHIRCase(syncFHIRCase);
    }

    /**
     * @see UgandaEMRSyncService#getAllSyncFhirProfile()
     */
    @Override
    public List<SyncFhirProfile> getAllSyncFhirProfile() {
        return dao.getAllSyncFhirProfile();
    }


    /**
     * @see UgandaEMRSyncService#getSyncFhirCasesByProfile(SyncFhirProfile)
     */
    @Override
    public List<SyncFhirCase> getSyncFhirCasesByProfile(SyncFhirProfile syncFhirProfile) {
        return dao.getSyncFhirCasesByProfile(syncFhirProfile);
    }


    /**
     * @see UgandaEMRSyncService#testOrderHasResults(Order)
     */
    public boolean testOrderHasResults(Order order) {
        boolean hasOrder = false;

        List list = Context.getAdministrationService().executeSQL("select obs_id from obs where order_id=" + order.getOrderId() + "", true);

        if (!list.isEmpty()) {
            hasOrder = true;
        } else if (resultsEnteredOnEncounter(order)) {

            hasOrder = true;
        }
        return hasOrder;
    }


    /**
     * Checks if the test ordered already has detached results entered on separately on the encounter the encounter
     *
     * @param order order to be checked.
     * @return true when results have already been entered or false when results have not yet been entered
     */
    private boolean resultsEnteredOnEncounter(Order order) {
        if (order == null || order.getEncounter() == null || order.getConcept() == null) {
            return false;
        }

        Set<Obs> allObs = order.getEncounter().getAllObs(false);
        List<Concept> setMembers = order.getConcept().getSetMembers();
        boolean isPanelOrder = setMembers != null && !setMembers.isEmpty();

        for (Obs obs : allObs) {
            if (obs == null || obs.getConcept() == null) {
                continue;
            }

            boolean sameOrder = obs.getOrder() != null && obs.getOrder().equals(order);

            if (isPanelOrder) {
                if ((sameOrder || setMembers.contains(obs.getConcept())) && hasObsResult(obs)) {
                    return true;
                }
            } else {
                if ((sameOrder || obs.getConcept().equals(order.getConcept())) && hasObsResult(obs)) {
                    return true;
                }
            }
        }

        return false;
    }

    private boolean hasObsResult(Obs obs) {
        if (obs == null) {
            return false;
        }

        if (obs.isObsGrouping()) {
            Set<Obs> groupMembers = obs.getGroupMembers();
            if (groupMembers == null || groupMembers.isEmpty()) {
                return false;
            }

            for (Obs member : groupMembers) {
                if (hasObsResult(member)) {
                    return true;
                }
            }

            return false;
        }

        String value = obs.getValueAsString(Locale.ENGLISH);
        return value != null && !value.trim().isEmpty();
    }

    /**
     * @see UgandaEMRSyncService#getSyncFhirProfileByName(String)
     */
    public List<SyncFhirProfile> getSyncFhirProfileByName(String name) {
        return dao.getSyncFhirProfileByName(name);
    }


    /**
     * @see UgandaEMRSyncService#getSyncFhirCaseByUUDI(String)
     */
    @Override
    public SyncFhirCase getSyncFhirCaseByUUDI(String uuid) {
        return dao.getSyncFhirCaseByUUDI(uuid);
    }


    /**
     * @see UgandaEMRSyncService#getAllSyncFhirCase()
     */
    @Override
    public List<SyncFhirCase> getAllSyncFhirCase() {
        return dao.getAllSyncFhirCase();
    }


    /**
     * @see UgandaEMRSyncService#getSyncFhirCaseById(Integer)
     */
    @Override
    public SyncFhirCase getSyncFhirCaseById(Integer id) {
        return dao.getSyncFhirCaseById(id);
    }


    /**
     * @see UgandaEMRSyncService#getAllSyncFhirProfileLog()
     */
    @Override
    public List<SyncFhirProfileLog> getAllSyncFhirProfileLog() {
        return dao.getAllSyncFhirProfileLog();
    }


    /**
     * @see UgandaEMRSyncService#getSyncFhirProfileLogByUUID(String)
     */
    @Override
    public SyncFhirProfileLog getSyncFhirProfileLogByUUID(String uuid) {
        return dao.getSyncFhirProfileLogByUUID(uuid);
    }


    /**
     * @see UgandaEMRSyncService#getSyncFhirProfileLogById(Integer)
     */
    @Override
    public SyncFhirProfileLog getSyncFhirProfileLogById(Integer id) {
        return dao.getSyncFhirProfileLogById(id);
    }

    /**
     * @see UgandaEMRSyncService#getAllFHirResources()
     */
    @Override
    public List<SyncFhirResource> getAllFHirResources() {
        return dao.getAllFHirResources();
    }

    /**
     * @see UgandaEMRSyncService#getSyncFhirResourceByUUID(String)
     */
    @Override
    public SyncFhirResource getSyncFhirResourceByUUID(String uuid) {
        return dao.getSyncFhirResourceByUUID(uuid);
    }


    /**
     * @see UgandaEMRSyncService#getSyncFhirProfileLogByProfile(SyncFhirProfile)
     */
    @Override
    public List<SyncFhirProfileLog> getSyncFhirProfileLogByProfile(SyncFhirProfile syncFhirProfile) {
        return dao.getSyncFhirProfileLogByProfile(syncFhirProfile);
    }

    /**
     * @see UgandaEMRSyncService#addTestResultsToEncounter(String, Order)
     */
    public List<Encounter> addTestResultsToEncounter(String bundleResults, Order order) {
        Encounter encounter = order != null ? order.getEncounter() : null;

        List<Encounter> touchedEncounters = new ArrayList<>();
        JSONObject bundle = new JSONObject(bundleResults);

        if (!bundle.has("entry")) {
            return touchedEncounters;
        }

        JSONArray entryArray = bundle.getJSONArray("entry");
        JSONArray diagnosticReports = searchForJSONOBJECTSByKey(entryArray, "resourceType", "DiagnosticReport");
        JSONArray observations = searchForJSONOBJECTSByKey(entryArray, "resourceType", "Observation");

        for (Object jsonObject : diagnosticReports) {
            JSONObject diagnosticReport = new JSONObject(jsonObject.toString());
            List<Encounter> processedEncounters = processTestResults(diagnosticReport, encounter, observations, order);

            for (Encounter processedEncounter : processedEncounters) {
                if (!touchedEncounters.contains(processedEncounter)) {
                    touchedEncounters.add(processedEncounter);
                }
            }
        }

        return touchedEncounters;
    }


    private JSONArray searchForJSONOBJECTSByKey(JSONArray array, String key, String searchValue) {
        JSONArray filtedArray = new JSONArray();
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = null;
            try {
                obj = array.getJSONObject(i);
                if (obj.getJSONObject("resource").getString(key).equals(searchValue)) {
                    filtedArray.put(obj);
                }
            } catch (JSONException e) {
                log.error(e);
            }
        }

        return filtedArray;
    }

    private JSONObject searchForJSONOBJECTByKey(JSONArray array, String key, String searchValue) {

        JSONObject obj = null;
        for (int i = 0; i < array.length(); i++) {

            try {
                obj = array.getJSONObject(i);
                if (obj.getJSONObject("resource").getString(key).equals(searchValue)) {
                    return obj;
                }
            } catch (JSONException e) {
                log.error("",e);
            }
        }

        return obj;
    }

    private Order getOrderFromFHIRObs(JSONObject jsonObject) {
        String orderUUID = jsonObject.getJSONArray("basedOn").getJSONObject(0).getString("reference").replace("ServiceRequest/", "");
        return Context.getOrderService().getOrderByUuid(orderUUID);
    }

    private Concept getConceptFromCodableConcept(JSONObject codableConcept) {
        for (int i = 0; i < codableConcept.getJSONArray("coding").length(); i++) {
            JSONObject orderFHIRConcept = codableConcept.getJSONArray("coding").getJSONObject(i);
            String orderCode = orderFHIRConcept.getString("code");
            Concept concept = null;
            String orderCodeSystem = orderFHIRConcept.getString("system");

            if (getConceptSourceBySystemURL(orderCodeSystem) != null) {
                concept = Context.getConceptService().getConceptByMapping(orderCode, getConceptSourceBySystemURL(orderCodeSystem).getName());
            }

            return concept;
        }
        return null;
    }

    private List<Encounter> processTestResults(JSONObject diagonisisReportJsonObject, Encounter encounter,
                                               JSONArray observationArray, Order order) {
        JSONObject diagnosticReport = diagonisisReportJsonObject.getJSONObject("resource");
        List<Encounter> encounters = new ArrayList<>();

        if (!diagnosticReport.has("result")) {
            return encounters;
        }

        JSONArray resultArray = diagnosticReport.getJSONArray("result");

        for (Object resultReferenceObject : resultArray) {
            JSONObject resultReference = new JSONObject(resultReferenceObject.toString());
            String searchKey = resultReference.getString("reference").replace("Observation/", "");

            JSONObject observationWrapper = searchForJSONOBJECTByKey(observationArray, "id", searchKey);
            if (observationWrapper == null || !observationWrapper.has("resource")) {
                continue;
            }

            JSONObject observation = observationWrapper.getJSONObject("resource");

            Order currentOrder = order;
            Encounter currentEncounter = encounter;

            if (currentOrder == null) {
                currentOrder = getOrderFromFHIRObs(observation);
                if (currentOrder == null) {
                    continue;
                }
                currentEncounter = currentOrder.getEncounter();
            }

            if (currentEncounter == null) {
                continue;
            }

            Obs obs = createObsFromFHIRObervation(observation, currentOrder, observation.has("hasMember"));
            if (obs == null) {
                continue;
            }

            if (observation.has("hasMember") && observation.getJSONArray("hasMember").length() > 0) {
                JSONArray hasMemberArray = observation.getJSONArray("hasMember");

                for (int i = 0; i < hasMemberArray.length(); i++) {
                    String paramReference = hasMemberArray.getJSONObject(i).getString("reference")
                            .replace("Observation/", "");

                    JSONObject parameterWrapper = searchForJSONOBJECTByKey(observationArray, "id", paramReference);
                    if (parameterWrapper == null || !parameterWrapper.has("resource")) {
                        continue;
                    }

                    JSONObject parameters = parameterWrapper.getJSONObject("resource");
                    Obs parameterObs = createObsFromFHIRObervation(parameters, currentOrder, parameters.has("hasMember"));

                    if (parameterObs != null) {
                        obs.addGroupMember(parameterObs);
                    }
                }
            }

            currentEncounter.addObs(obs);
            Context.getEncounterService().saveEncounter(currentEncounter);

            if (!encounters.contains(currentEncounter)) {
                encounters.add(currentEncounter);
            }
        }

        return encounters;
    }

    private SyncTask logResultsRecieved(Order order) {
        UgandaEMRSyncService ugandaEMRSyncService = Context.getService(UgandaEMRSyncService.class);
        SyncTaskType syncTaskType = ugandaEMRSyncService.getSyncTaskTypeByUUID(ALIS_SYNC_TASK_TYPE_UUID);
        SyncTask syncTask = new SyncTask();
        syncTask.setActionCompleted(true);
        syncTask.setStatusCode(CONNECTION_SUCCESS_200);
        syncTask.setSyncTaskType(syncTaskType);
        syncTask.setSentToUrl(syncTaskType.getUrl()); // FIX: Set required URL field
        syncTask.setDateSent(order.getDateActivated());
        syncTask.setStatus("Completed");
        syncTask.setSyncTask(order.getConcept().getName().getName());
        syncTask.setRequireAction(false);

        return ugandaEMRSyncService.saveSyncTask(syncTask);

    }

    private Obs createObsFromFHIRObervation(JSONObject observation, Order order, boolean isSet) {

        Concept concept = getConceptFromCodableConcept(observation.getJSONObject("code"));
        if (concept != null) {
            Obs obs = createObs(order.getEncounter(), order, concept, null, null, null);
            assert obs != null;
            if (!isSet) {
                switch (concept.getDatatype().getUuid()) {
                    case ConceptDatatype.CODED_UUID:
                        Concept valueCodedConcept = getConceptFromCodableConcept(observation.getJSONObject("valueCodeableConcept"));
                        obs.setValueCoded(valueCodedConcept);
                        break;
                    case ConceptDatatype.NUMERIC_UUID:
                        obs.setValueNumeric(observation.getJSONObject("valueQuantity").getDouble("value"));

                        break;
                    case ConceptDatatype.BOOLEAN_UUID:
                        obs.setValueBoolean(observation.getBoolean("valueBoolean"));

                        break;
                    case ConceptDatatype.TEXT_UUID:
                        obs.setValueText(observation.getString("valueString"));
                        break;
                }
                if (obs.getValueAsString(Locale.ENGLISH).isEmpty()) {
                    return null;
                }
            }

            return obs;
        } else {
            return null;
        }

    }


    private ConceptSource getConceptSourceBySystemURL(String systemURL) {
        FhirConceptSourceService fhirConceptSourceService = null;

        try {
            Field serviceContextField = Context.class.getDeclaredField("serviceContext");
            serviceContextField.setAccessible(true);

            ApplicationContext applicationContext =
                    ((ServiceContext) serviceContextField.get(null)).getApplicationContext();
            fhirConceptSourceService = applicationContext.getBean(FhirConceptSourceService.class);
        } catch (NoSuchFieldException | IllegalAccessException e) {
            log.error("Failed to get FhirConceptSourceService", e);
            return null;
        }

        if (fhirConceptSourceService == null || systemURL == null || systemURL.trim().isEmpty()) {
            return null;
        }

        Optional<FhirConceptSource> exactMatch = fhirConceptSourceService.getFhirConceptSourceByUrl(systemURL);
        if (exactMatch.isPresent()) {
            return exactMatch.get().getConceptSource();
        }

        URI systemUri;
        try {
            systemUri = new URI(systemURL.trim());
        } catch (Exception e) {
            log.error("Invalid system URL: " + systemURL, e);
            return null;
        }

        String systemHost = systemUri.getHost();
        if (systemHost != null && systemHost.startsWith("www.")) {
            systemHost = systemHost.substring(4);
        }

        String systemPath = systemUri.getPath() == null || systemUri.getPath().isEmpty()
                ? "/"
                : systemUri.getPath();

        FhirConceptSource bestMatch = null;
        int bestPathLength = -1;

        for (FhirConceptSource fhirConceptSource : fhirConceptSourceService.getFhirConceptSources()) {
            if (fhirConceptSource.getUrl() == null || fhirConceptSource.getUrl().trim().isEmpty()) {
                continue;
            }

            try {
                URI candidateUri = new URI(fhirConceptSource.getUrl().trim());
                String candidateHost = candidateUri.getHost();
                if (candidateHost != null && candidateHost.startsWith("www.")) {
                    candidateHost = candidateHost.substring(4);
                }

                String candidatePath = candidateUri.getPath() == null || candidateUri.getPath().isEmpty()
                        ? "/"
                        : candidateUri.getPath();

                if (systemHost == null || candidateHost == null || !systemHost.equalsIgnoreCase(candidateHost)) {
                    continue;
                }

                if (systemPath.equals(candidatePath)) {
                    return fhirConceptSource.getConceptSource();
                }

                if (systemPath.startsWith(candidatePath) && candidatePath.length() > bestPathLength) {
                    bestMatch = fhirConceptSource;
                    bestPathLength = candidatePath.length();
                }
            } catch (Exception e) {
                log.warn("Skipping invalid concept source URL: " + fhirConceptSource.getUrl(), e);
            }
        }

        return bestMatch != null ? bestMatch.getConceptSource() : null;
    }

    /**
     * @see UgandaEMRSyncService#getSyncedFHirResources(SyncFhirProfile)
     */
    @Override
    public List<SyncFhirResource> getSyncedFHirResources(SyncFhirProfile syncFhirProfile) {
        return dao.getSyncedFHirResources(syncFhirProfile);
    }

    @Override
    public Patient createPatientsFromFHIR(String patientDataString) throws ParseException {
        PatientService patientService = Context.getPatientService();

        JSONObject patientData = new JSONObject(patientDataString);

        Date date = new SimpleDateFormat("yyyy-MM-dd").parse(patientData.get("birthDate").toString());

        String gender = String.valueOf(patientData.get("gender"));

        PersonName patientName = getPatientNames(patientData);

        Patient patient = new Patient();
        patient.addName(patientName);
        patient.setBirthdate(date);
        patient.setGender(gender);
        JSONArray patientIdentifiersObject = (JSONArray) patientData.getJSONArray("identifier");

        patient = getPatientIdentifiers(patientIdentifiersObject, patient);

        return patientService.savePatient(patient);
    }

    public Patient updatePatientsFromFHIR(String bundleString, String identifierUUID, String identifierName) {
        Patient patient = null;
        PatientService patientService = Context.getPatientService();
        JSONObject bundle = new JSONObject(bundleString);

        if (bundle.has("resourceType") && bundle.getString("resourceType").equals("Bundle") && bundle.getJSONArray("entry").length() > 0) {
            JSONArray bundleResourceObjects = bundle.getJSONArray("entry");

            for (int i = 0; i < bundleResourceObjects.length(); i++) {
                JSONObject patientResource = bundleResourceObjects.getJSONObject(i).getJSONObject("resource");
                patient = patientService.getPatientByUuid(patientResource.getString("id"));


                if (patient != null && patient.getPatientIdentifiers(patientService.getPatientIdentifierTypeByUuid(PATIENT_ID_TYPE_UIC_UUID)).size() > 0) {
                    if (patientResource.getJSONObject("type").get("text").toString().equals(PATIENT_ID_TYPE_UIC_NAME)) {
                        patient.addIdentifier(createPatientIdentifierByIdentifierTypeName(patientResource.get("value").toString(), patientResource.getJSONObject("type").get("text").toString()));
                    }
                }
                patientService.savePatient(patient);
            }
        }
        return patient;
    }

    @Override
    public List<SyncFhirResource> getSyncedFHirResources(SyncFhirProfile syncFhirProfile, Date dateSyncedFrom, Date dateSyncedTo) {
        return dao.getSyncedFHirResources(syncFhirProfile, dateSyncedFrom, dateSyncedTo);
    }

    private PersonName getPatientNames(JSONObject jsonObject) {
        JSONObject patientNamesObject = jsonObject.getJSONArray("name").getJSONObject(0);
        PersonName personName = new PersonName();

        if (patientNamesObject.get("family") != null) {
            personName.setFamilyName(patientNamesObject.get("family").toString());
        }

        if (jsonObject.getJSONArray("name").getJSONObject(0).getJSONArray("given").length() >= 2
                && jsonObject.getJSONArray("name").getJSONObject(0).getJSONArray("given").get(1) != null) {
            personName.setMiddleName(jsonObject.getJSONArray("name").getJSONObject(0).getJSONArray("given").get(1)
                    .toString());
        }

        if (jsonObject.getJSONArray("name").getJSONObject(0).getJSONArray("given").length() >= 1
                && jsonObject.getJSONArray("name").getJSONObject(0).getJSONArray("given").get(0) != null) {
            personName.setGivenName(jsonObject.getJSONArray("name").getJSONObject(0).getJSONArray("given").get(0).toString());
        }

        return personName;
    }

    private List<Identifier> getPatientIdentifiers(JSONArray jsonArray) {
        List<Identifier> identifiers = new ArrayList<Identifier>();
        for (Object idenrifierobject : jsonArray) {
            JSONObject jsonObject = new JSONObject(idenrifierobject.toString());
            Identifier identifier = new Identifier();
            identifier.setIdentifier(jsonObject.get("identifier").toString());
            identifier.setIdentifierType(jsonObject.get("identifierType").toString());
            identifier.setIdentifierTypeName(Context.getPatientService()
                    .getPatientIdentifierTypeByUuid(jsonObject.get("identifierType").toString()).getName());
            identifiers.add(identifier);
        }
        return identifiers;
    }

    private Patient getPatientIdentifiers(JSONArray jsonArray, Patient patient) {
        PatientService patientService = Context.getPatientService();
        UgandaEMRSyncService ugandaEMRSyncService = Context.getService(UgandaEMRSyncService.class);
        if (jsonArray.length() > 0) {
            for (Object o : jsonArray) {
                JSONObject jsonObject = new JSONObject(o.toString());
                if (jsonObject.getJSONObject("type").get("text").toString().equals(PATIENT_ID_TYPE_NIN_NAME) || jsonObject.getJSONObject("type").get("text").toString().equals(PATIENT_ID_TYPE_UIC_NAME)) {
                    patient.addIdentifier(createPatientIdentifierByIdentifierTypeName(
                            jsonObject.get("value").toString(), jsonObject.getJSONObject("type").get("text").toString()));
                }
            }
        }

        patient.addIdentifier(generatePatientIdentifier());

        return patient;
    }


    private PatientIdentifier createPatientIdentifierByIdentifierTypeName(String identifier, String identifierTypeName) {
        PatientService patientService = Context.getPatientService();
        PatientIdentifier patientIdentifier = new PatientIdentifier();
        patientIdentifier.setIdentifierType(patientService.getPatientIdentifierTypeByName(identifierTypeName));
        patientIdentifier.setIdentifier(identifier);
        return patientIdentifier;
    }

    private PatientIdentifier generatePatientIdentifier() {
        IdentifierSourceService identifierSourceService = Context.getService(IdentifierSourceService.class);
        IdentifierSource idSource = identifierSourceService.getIdentifierSource(1);
        PatientService patientService = Context.getPatientService();

        UUID uuid = UUID.randomUUID();

        PatientIdentifierType patientIdentifierType = patientService.getPatientIdentifierTypeByUuid("05a29f94-c0ed-11e2-94be-8c13b969e334");

        PatientIdentifier patientIdentifier = new PatientIdentifier();
        patientIdentifier.setIdentifierType(patientIdentifierType);
        String identifier = identifierSourceService.generateIdentifier(idSource, "New OpenMRS ID with CheckDigit");
        patientIdentifier.setIdentifier(identifier);
        patientIdentifier.setPreferred(true);
        patientIdentifier.setUuid(String.valueOf(uuid));

        return patientIdentifier;
    }

    public boolean patientFromFHIRExists(String patientDataString) {
        boolean patientExists = false;
        for (Object o : new JSONObject(patientDataString).getJSONArray("identifier")) {
            JSONObject jsonObject = new JSONObject(o.toString());
            PatientService patientService = Context.getPatientService();
            List<PatientIdentifier> patientIdentifier = patientService.getPatientIdentifiers(jsonObject.get("value").toString(), null, null, null, null);

            if (patientIdentifier.size() > 0) {
                patientExists = true;
            }
        }
        return patientExists;
    }

    @Override
    public List<SyncTaskType> getSyncTaskTypeByName(String name) {
        return dao.getSyncTaskTypeByName(name);
    }

    @Override
    public SyncTaskType getSyncTaskTypeById(Integer id) {
        return dao.getSyncTaskTypeById(id);
    }

    @Override
    public List<SyncTask> getSyncTasksByType(SyncTaskType syncTaskType, Date synceDateFrom, Date synceDateTo) {
        return dao.getSyncTasksByType(syncTaskType, synceDateFrom, synceDateTo);
    }

    public SyncTask getSyncTaskByUUID(String uniqueId) {
        return dao.getSyncTaskByUUID(uniqueId);
    }

    public SyncTask getSyncTaskById(Integer uniqueId) {
        return dao.getSyncTaskById(uniqueId);
    }

    @Override
    public List<SyncFhirResource> getSyncFHIRResourceBySyncFhirProfile(SyncFhirProfile syncFhirProfile, String synceDateFrom, String synceDateTo) {
        try {
            return dao.getSyncResourceBySyncFhirProfile(syncFhirProfile, synceDateFrom, synceDateTo);
        } catch (UgandaEMRSyncException e) {
            throw new APIException("Validation error in getSyncFHIRResourceBySyncFhirProfile: " + e.getMessage(), e);
        }
    }

    public List<SyncTask> getSyncTasksByType(SyncTaskType syncTaskType) {
        return dao.getSyncTasksByType(syncTaskType);
    }

    public List<SyncTask> searchSyncTask(SyncTaskType syncTaskType, Integer statusCode, Date fromDate, Date toDate) {
        return dao.searchSyncTask(syncTaskType, statusCode, fromDate, toDate);
    }

    @Override
    public void deleteSyncTask(String syncTask, SyncTaskType syncTaskType) {
        try {
            dao.deleteUnSuccessfulSyncTasks(syncTask, syncTaskType);
        } catch (UgandaEMRSyncException e) {
            throw new APIException("Validation error in deleteSyncTask: " + e.getMessage(), e);
        }
    }


    /**
     * Processes and retrieves a list of stock requisitions that need to be synchronized.
     *
     * @return A list of JSON objects representing requisitions to sync.
     */
    private List<JSONObject> processRequisitionsToSync() {
        try {
            // Fetch required global properties
            String storeId = Context.getAdministrationService().getGlobalProperty(MODULE_ID + ".eafya.storeId");
            String sourceStoreId = Context.getAdministrationService().getGlobalProperty(MODULE_ID + ".eafya.sourceStoreId");

            // Ensure store IDs are valid numbers
            int destinationStoreId = parseIntegerOrLog(storeId, "storeId");
            int sourceStoreIdInt = parseIntegerOrLog(sourceStoreId, "sourceStoreId");

            // Fetch required services and attributes
            StockManagementService stockManagementService = Context.getService(StockManagementService.class);
            ProviderAttributeType providerAttributeType = Objects.requireNonNull(
                    Context.getProviderService().getProviderAttributeTypeByUuid("d376f27c-cb93-45b4-be0a-6be88c520233"),
                    "ProviderAttributeType is required"
            );
            StockSource stockSource = Objects.requireNonNull(
                    stockManagementService.getStockSourceByUuid("9babcc02-fc0b-11ef-ab84-28977ca9db4b"),
                    "StockSource is required"
            );
            StockOperationType stockOperationType = Objects.requireNonNull(
                    stockManagementService.getStockOperationTypeByUuid("7073e8f4-eb6b-11ef-80d7-730ad71afb9c"),
                    "StockOperationType is required"
            );

            // Set up search filter
            StockOperationSearchFilter filter = new StockOperationSearchFilter();
            filter.setStatus(Collections.singletonList(StockOperationStatus.SUBMITTED));
            filter.setStockSourceId(stockSource.getId());
            filter.setOperationTypeId(Collections.singletonList(stockOperationType.getId()));

            // Fetch stock operations
            Result<StockOperationDTO> results = stockManagementService.findStockOperations(filter);
            List<JSONObject> requisitions = new ArrayList<>();

            for (StockOperationDTO stockOperationDTO : results.getData()) {
                StockOperation stockOperation = stockManagementService.getStockOperationByUuid(stockOperationDTO.getUuid());

                // Check if the requisition has already been processed
                if (!getSyncTaskTypeByName(stockOperation.getUuid()).isEmpty()) {
                    continue;
                }

                Provider provider = fetchProviderForUser(stockOperationDTO.getCreator());

                // Process stock operation items
                JSONArray items = processRequisitionItems(stockOperation.getStockOperationItems(), stockSource, provider, providerAttributeType);

                if (!items.isEmpty()) {
                    JSONObject requisition = new JSONObject();
                    String eaFYAID = getProviderAttributeByType(provider.getAttributes(), providerAttributeType);

                    requisition.put("created_by_id", parseIntegerOrReturnString(eaFYAID));
                    requisition.put("destination_store_id", destinationStoreId);
                    requisition.put("source_store_id", sourceStoreIdInt);
                    requisition.put("requester_comment", stockOperation.getOperationNumber() + ": " + stockOperation.getRemarks());
                    requisition.put("internal_requisition_no", stockOperation.getOperationNumber());
                    requisition.put("internal_requisition_uuid", stockOperation.getUuid());
                    requisition.put("items", items);

                    requisitions.add(requisition);
                }
            }

            return requisitions;
        } catch (Exception e) {
            log.error("Error processing requisitions to sync", e);
            return Collections.emptyList();
        }
    }

    private String generateSpecimen(Order order) throws UgandaEMRSyncException {
        if (order == null) {
            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.VALIDATION_ERROR,
                    "Cannot generate specimen: order is null"
            );
        }

        if (!(order instanceof TestOrder)) {
            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.VALIDATION_ERROR,
                    "Cannot generate specimen: order is not a TestOrder"
            );
        }

        TestOrder testOrder = (TestOrder) order;

        // Validate required fields
        if (testOrder.getSpecimenSource() == null) {
            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.VALIDATION_ERROR,
                    "Cannot generate specimen for order " + testOrder.getAccessionNumber() + ": specimenSource is null"
            );
        }

        if (testOrder.getPatient() == null) {
            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.VALIDATION_ERROR,
                    "Cannot generate specimen for order " + testOrder.getAccessionNumber() + ": patient is null"
            );
        }

        if (testOrder.getOrderer() == null) {
            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.VALIDATION_ERROR,
                    "Cannot generate specimen for order " + testOrder.getAccessionNumber() + ": orderer is null"
            );
        }

        if (testOrder.getDateActivated() == null) {
            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.VALIDATION_ERROR,
                    "Cannot generate specimen for order " + testOrder.getAccessionNumber() + ": dateActivated is null"
            );
        }

        try {
            String specimenString = "{\"fullUrl\":\"urn:uuid:%s\",\"resource\":{\"resourceType\":\"Specimen\",\"id\":\"%s\",\"type\":{\"coding\":[{\"system\":\"http://snomed.info/sct\",\"code\":\"%s\",\"display\":\"Plasma specimen\"}]},\"subject\":{\"reference\":\"Patient/%s\",\"type\":\"Patient\"},\"collection\":{\"collectedDateTime\":\"%s\",\"collector\":{\"reference\":\"Practitioner/%s\"}},\"processing\":[{\"description\":\"Centrifugation\",\"timeDateTime\":\"%s\"}]},\"request\":{\"method\":\"POST\",\"url\":\"Specimen\"}}";
            JSONObject jsonObject = new JSONObject(specimenString);
            JSONArray codding = new JSONArray();

            if (testOrder.getAccessionNumber() != null) {
                jsonObject.put("fullUrl", "urn:uuid:" + testOrder.getAccessionNumber());
                jsonObject.getJSONObject("resource").put("id", testOrder.getAccessionNumber());
            }

            // Process specimen source concept mappings
            Collection<ConceptMap> conceptMappings = testOrder.getSpecimenSource().getConceptMappings();
            if (conceptMappings != null && !conceptMappings.isEmpty()) {
                for (ConceptMap conceptMap : conceptMappings) {
                    if (conceptMap != null && conceptMap.getConceptReferenceTerm() != null &&
                            conceptMap.getConceptReferenceTerm().getConceptSource() != null) {
                        String system = null;
                        if (conceptMap.getConceptReferenceTerm().getConceptSource().getHl7Code() != null) {
                            system = conceptMap.getConceptReferenceTerm().getConceptSource().getHl7Code();
                        } else {
                            system = conceptMap.getConceptReferenceTerm().getConceptSource().getName();
                        }
                        codding.put(new JSONObject(String.format(
                                "{\"system\":\"%s\",\"code\":\"%s\",\"display\":\"%s\"}",
                                system,
                                conceptMap.getConceptReferenceTerm().getCode(),
                                conceptMap.getConceptReferenceTerm().getName()
                        )));
                    }
                }
            } else {
                log.warn("No concept mappings found for specimen source in order: " + testOrder.getAccessionNumber());
            }

            jsonObject.getJSONObject("resource").put("collection", new JSONObject(String.format(
                    "{\"collectedDateTime\":\"%s\",\"collector\":{\"reference\":\"Practitioner/%s\"}}",
                    testOrder.getDateActivated().toString().replace(" ", "T"),
                    testOrder.getOrderer().getUuid()
            )));

            jsonObject.getJSONObject("resource").put("processing", new JSONArray(String.format(
                    "[{\"description\":\"Centrifugation\",\"timeDateTime\":\"%s\"}]",
                    testOrder.getDateActivated().toString().replace(" ", "T")
            )));

            jsonObject.getJSONObject("resource").getJSONObject("type").put("coding", codding);
            jsonObject.getJSONObject("resource").getJSONObject("subject").put("reference", "Patient/" + testOrder.getPatient().getUuid());
            jsonObject.getJSONObject("resource").getJSONObject("subject").put("type", "Patient");

            return jsonObject.toString();
        } catch (Exception exception) {
            log.error("Error generating specimen for order: " + testOrder.getAccessionNumber(), exception);
            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.PARSING_ERROR,
                    "Failed to generate specimen for order " + testOrder.getAccessionNumber() + ": " + exception.getMessage(),
                    exception
            );
        }
    }

    /**
     * Parses a string into an integer, logs an error if parsing fails, and returns 0 as default.
     */
    private int parseIntegerOrLog(String value, String fieldName) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            log.error("Invalid value for " + fieldName + ":" + value, e);
            return 0; // Return a default or handle appropriately
        }
    }

    /**
     * Fetches the provider associated with the given user ID.
     */
    private Provider fetchProviderForUser(Integer userId) {
        try {
            Collection<Provider> providers = Context.getProviderService()
                    .getProvidersByPerson(Context.getUserService().getUser(userId).getPerson(), false);
            return providers.stream().findFirst().orElse(null);
        } catch (Exception e) {
            log.error("Error fetching provider for user ID:" + userId, e);
            return null;
        }
    }


    /**
     * Sends stock requisition data to an external system and logs the response.
     *
     * @return A list of sent requisition numbers, or an empty list if none were sent.
     */
    public List<String> getSendRequisitionStock() {
        UgandaEMRHttpURLConnection ugandaEMRHttpURLConnection = new UgandaEMRHttpURLConnection();
        StockManagementService stockManagementService = Context.getService(StockManagementService.class);
        UgandaEMRSyncService syncService = Context.getService(UgandaEMRSyncService.class);

        SyncTaskType syncTaskType = syncService.getSyncTaskTypeByUUID(EAFYA_STOCK_SYNC_TASK_UUID);
        if (syncTaskType == null) {
            log.error(String.format("Sync task type not found for UUID: %s", EAFYA_STOCK_SYNC_TASK_UUID));
            return Collections.emptyList();
        }

        String api = Context.getAdministrationService().getGlobalProperty(MODULE_ID + ".eafya.SendRequisitionStock");
        if (api == null || api.isEmpty()) {
            log.error(String.format("Global property %s is not set", MODULE_ID + ".eafya.SendRequisitionStock"));
            return Collections.emptyList();
        }

        String url = syncTaskType.getUrl() + api;
        String token = syncTaskType.getTokenType() + " " + syncTaskType.getUrlToken();

        List<String> successfulRequisitions = new ArrayList<>();

        try {
            for (JSONObject jsonObject : processRequisitionsToSync()) {
                if (jsonObject.optString("internal_requisition_uuid", "").isEmpty()) {
                    log.warn(String.format("Skipping requisition due to missing UUID: %s", jsonObject));
                    continue;
                }

                if (getSyncTaskBySyncTaskId(jsonObject.getString("internal_requisition_no")) != null) {
                    log.info(String.format("Requisition %s already synced, skipping.", jsonObject.getString("internal_requisition_no")));
                    continue;
                }

                boolean success = sendRequisition(jsonObject, syncTaskType, stockManagementService, ugandaEMRHttpURLConnection, url, token);
                if (success) {
                    successfulRequisitions.add(jsonObject.getString("internal_requisition_no"));
                }
            }
        } catch (Exception e) {
            log.error("Error syncing requisitions", e);
            logTransaction(syncTaskType, 500, "Internal Server Error", EAFYA_SMART_ERP_SEND_STOCK, e.getMessage(), new Date(), url, false, false);
        }

        return successfulRequisitions;
    }

    /**
     * Sends a single requisition to the external system.
     */
    private boolean sendRequisition(JSONObject jsonObject, SyncTaskType syncTaskType, StockManagementService stockManagementService,
                                    UgandaEMRHttpURLConnection ugandaEMRHttpURLConnection, String url, String token) {
        try {
            StockOperation stockOperation = stockManagementService.getStockOperationByUuid(jsonObject.getString("internal_requisition_uuid"));
            Map<String, Object> response = ugandaEMRHttpURLConnection.sendPostBy(url, syncTaskType.getUrlUserName(), syncTaskType.getUrlPassword(), null, jsonObject.toString(), false);

            return parseResponse(response, jsonObject, syncTaskType, stockManagementService, stockOperation, url);
        } catch (Exception e) {
            log.error(String.format("Error sending requisition %s to ", jsonObject.getString("internal_requisition_no"), url), e);
            logTransaction(syncTaskType, 500, "Error sending requisition", EAFYA_SMART_ERP_SEND_STOCK, e.getMessage(), new Date(), url, false, false);
            return false;
        }
    }

    /**
     * Parses and handles the response from the external system.
     */
    private boolean parseResponse(Map<String, Object> response, JSONObject jsonObject, SyncTaskType syncTaskType,
                                  StockManagementService stockManagementService, StockOperation stockOperation, String url) {
        if (response.isEmpty()) {
            log.warn(String.format("Empty response received while syncing requisition %s", jsonObject.getString("internal_requisition_no")));
            return false;
        }

        int responseCode = Integer.parseInt(response.get("responseCode").toString());
        if (responseCode == 200 || responseCode == 201) {
            JSONObject jsonResponse = new JSONObject(response);
            String externalRequisitionNumber = jsonResponse.getJSONObject("data").getString("requisition_number");
            String statusMessage = jsonResponse.getString("message");

            log.info(String.format("Requisition %s synced successfully. External ID: %s", jsonObject.getString("internal_requisition_no"), externalRequisitionNumber));

            logTransaction(syncTaskType, responseCode, null, externalRequisitionNumber, statusMessage, new Date(), url, true, false);
            logTransaction(syncTaskType, responseCode, null, jsonObject.getString("internal_requisition_no"), statusMessage, new Date(), url, false, false);

            // Update stock operation with external reference
            StockOperationDTO stockOperationDTO = generateStockOperationDTO(stockOperation);
            stockOperationDTO.setExternalReference(externalRequisitionNumber);
            stockManagementService.saveStockOperation(stockOperationDTO);

            return true;
        } else {
            String errorMessage = String.format("Failed to sync requisition %s: %s",
                    jsonObject.getString("internal_requisition_no"),
                    response.get("responseMessage").toString());
            log.error(errorMessage);

            logTransaction(syncTaskType, responseCode, null, EAFYA_SMART_ERP_SEND_STOCK, errorMessage, new Date(), url, false, false);
            return false;
        }
    }


    /**
     * Processes a set of stock operation items and converts them into a JSON array format.
     * Each stock operation item is matched with a stock reference, and relevant details
     * are extracted to create a structured JSON object.
     *
     * @param stockOperationItems   The set of stock operation items to process.
     * @param stockSource           The source of the stock references.
     * @param provider              The provider associated with the stock operation.
     * @param providerAttributeType The attribute type used to fetch provider details.
     * @return A JSONArray containing the processed stock operation items.
     */
    private JSONArray processRequisitionItems(Set<StockOperationItem> stockOperationItems, StockSource stockSource, Provider provider, ProviderAttributeType providerAttributeType) {
        JSONArray jsonArray = new JSONArray();

        for (StockOperationItem stockOperationItem : stockOperationItems) {
            try {
                Optional<StockItemReference> stockItemReferenceOpt = stockOperationItem.getStockItem().getReferences().stream()
                        .filter(reference -> reference.getReferenceSource().equals(stockSource))
                        .findFirst();

                if (stockItemReferenceOpt.isPresent()) {
                    StockItemReference stockItemReference = stockItemReferenceOpt.get();
                    String eaFYAID = getProviderAttributeByType(provider.getAttributes(), providerAttributeType);

                    JSONObject jsonObject = new JSONObject();
                    jsonObject.put("quantity", stockOperationItem.getQuantity());
                    jsonObject.put("expected_quantity", stockOperationItem.getQuantity());
                    jsonObject.put("product_id", parseIntegerOrReturnString(stockItemReference.getStockReferenceCode()));
                    jsonObject.put("created_by_id", parseIntegerOrReturnString(eaFYAID));

                    jsonArray.put(jsonObject);
                }
            } catch (Exception e) {
                log.error(String.format("Error processing stock operation item: {}", stockOperationItem), e);
            }
        }

        return jsonArray;
    }

    /**
     * Parses an integer if the input is numeric; otherwise, returns the string.
     */
    private Object parseIntegerOrReturnString(String value) {
        return (value != null && isInteger(value)) ? Integer.parseInt(value) : value;
    }

    public List<String> getIssuedStock() {
        UgandaEMRHttpURLConnection ugandaEMRHttpURLConnection = new UgandaEMRHttpURLConnection();
        SyncTaskType syncTaskType = Context.getService(UgandaEMRSyncService.class).getSyncTaskTypeByUUID(EAFYA_STOCK_SYNC_TASK_UUID);
        String api = Context.getAdministrationService().getGlobalProperty(MODULE_ID + ".eafya.getIssuedStock");
        String stockOperation = Context.getAdministrationService().getGlobalProperty(MODULE_ID + ".eafya.operation");

        List<SyncTask> syncTasks = getIncompleteActionSyncTask(syncTaskType.getUuid());

        String url = syncTaskType.getUrl() + api;
        Map response = null;

        for (SyncTask syncTask : syncTasks) {
            this.stockOperation = null;
            try {
                JSONObject requisition = new JSONObject();
                requisition.put("store_requisition_number", syncTask.getSyncTask());
                response = ugandaEMRHttpURLConnection.sendPostBy(url, syncTaskType.getUrlUserName(), syncTaskType.getUrlPassword(), null, requisition.toString(), false);
                if (!response.isEmpty() && response.get("responseCode").equals(200)) {
                    List receivedItems = (List) response.get("data");
                    if (!receivedItems.isEmpty()) {
                        processStockOperation(response, stockOperation);
                        if (this.stockOperation != null) {
                            try {
                                if (stockOperation.equals("Submitted")) {
                                    submitStockOperation(this.stockOperation);
                                } else if (stockOperation.equals("Completed")) {
                                    completeStockOperation(this.stockOperation);
                                }
                            } catch (Exception exception) {
                                log.error(exception);
                            }
                            syncTask.setActionCompleted(true);
                            saveSyncTask(syncTask);
                            logTransaction(syncTaskType, Integer.parseInt(response.get("responseCode").toString()), "Successfully received to stock from receive " + processedItems.size() + " Stock Items", EAFYA_SMART_ERP_RECEIVE_STOCK, response.get("responseMessage").toString(), new Date(), syncTaskType.getUrl() + api, false, false);

                            List<StockOperation> requisitionStockOperations = getStockOperationsByExternalReference(syncTask.getSyncTask());
                            if (requisitionStockOperations != null) {
                                for (StockOperation requisitionStockOperation : requisitionStockOperations) {
                                    if (requisitionStockOperation != null) {
                                        Context.getService(StockManagementService.class).approveStockOperation(generateStockOperationDTO(requisitionStockOperation));
                                    }
                                }
                            }
                        }
                    }
                } else if (!response.isEmpty()) {
                    logTransaction(syncTaskType, Integer.parseInt(response.get("responseCode").toString()), "failed to sync receive stock items from eAFYA", EAFYA_SMART_ERP_RECEIVE_STOCK, response.get("responseMessage").toString(), new Date(), syncTaskType.getUrl() + api, false, false);
                }
            } catch (Exception e) {
                log.error(e.getCause());
                logTransaction(syncTaskType, 500, "Internal Server Error: failed to sync receive stock items from erp", EAFYA_SMART_ERP_RECEIVE_STOCK, e.getCause().getMessage(), new Date(), syncTaskType.getUrl() + api, false, false);
            }
        }
        return Collections.emptyList();
    }

    private List<StockOperation> getStockOperationsByExternalReference(String externalReference) {
        List<StockOperation> stockOperations = new ArrayList<>();
        StockManagementService stockManagementService = Context.getService(StockManagementService.class);
        try {
            List list = Context.getAdministrationService().executeSQL(String.format("select uuid from stockmgmt_stock_operation where external_reference=\"%s\"", externalReference), true);
            if (list.size() > 0) {
                for (Object stockOperationUuid : list) {
                    StockOperation stockOperation = stockManagementService.getStockOperationByUuid(((ArrayList) stockOperationUuid).get(0).toString());
                    stockOperations.add(stockOperation);
                }
            }
        } catch (Exception exception) {
            log.error(exception);
        }
        return stockOperations;
    }


    /**
     * Records an outbound/inbound transaction related to lab result fetching, including
     * response status and payload summary for auditing and troubleshooting.
     *
     * @param syncTaskType    sync task type configuration (endpoint details)
     * @param statusCode      HTTP-like response code or internal error code
     * @param statusMessage   summary message to log
     * @param logName         accession/sample identifier or order reference
     * @param status          response details or server message
     * @param date            time of the transaction
     * @param url             endpoint URL
     * @param actionRequired  whether request was successful (implementation-specific)
     * @param actionCompleted whether results were processed/saved (implementation-specific)
     */
    private void logTransaction(SyncTaskType syncTaskType, Integer statusCode, String statusMessage, String logName, String status, Date date, String url, boolean actionRequired, boolean actionCompleted) {
        UgandaEMRSyncService ugandaEMRSyncService = Context.getService(UgandaEMRSyncService.class);
        List<SyncTask> syncTasks = ugandaEMRSyncService.getSyncTasksBySyncTaskId(logName).stream().filter(syncTask -> syncTask.getSyncTaskType().equals(syncTaskType)).collect(Collectors.toList());
        if (!syncTasks.isEmpty()) {
            SyncTask existingTask = syncTasks.get(0);
            existingTask.setRequireAction(actionRequired);
            existingTask.setStatus(status);
            existingTask.setStatusCode(statusCode);
            existingTask.setActionCompleted(actionCompleted);
            existingTask.setDateSent(new Date());
            ugandaEMRSyncService.saveSyncTask(existingTask);
        } else {
            SyncTask newSyncTask = new SyncTask();
            newSyncTask.setCreator(Context.getUserService().getUser(1));
            newSyncTask.setSentToUrl(syncTaskType.getUrl());
            newSyncTask.setRequireAction(actionRequired);
            newSyncTask.setStatus(status);
            newSyncTask.setStatusCode(statusCode);
            newSyncTask.setActionCompleted(actionCompleted);
            newSyncTask.setSyncTask(logName);
            newSyncTask.setSyncTaskType(syncTaskType);
            newSyncTask.setSyncTaskType(syncTaskType);
            newSyncTask.setDateSent(new Date());
            ugandaEMRSyncService.saveSyncTask(newSyncTask);
        }
    }

    private StockOperation submitStockOperation(StockOperation stockOperation) {
        StockManagementService stockManagementService = Context.getService(StockManagementService.class);
        StockOperationDTO stockOperationDTO = generateStockOperationDTO(stockOperation);
        if (stockOperationDTO != null) {
            stockManagementService.submitStockOperation(stockOperationDTO);
        }

        return stockOperation;
    }

    private StockOperation completeStockOperation(StockOperation stockOperation) {
        StockManagementService stockManagementService = Context.getService(StockManagementService.class);
        StockOperationDTO stockOperationDTO = generateStockOperationDTO(stockOperation);
        if (stockOperationDTO != null) {
            stockOperationDTO.setCompletedBy(Context.getAuthenticatedUser().getUserId());
            stockOperationDTO.setCompletedDate(new Date());
            stockManagementService.completeStockOperation(stockOperationDTO);
        }

        return stockOperation;
    }

    private StockOperationDTO generateStockOperationDTO(StockOperation stockOperation) {
        StockOperationSearchFilter filter = new StockOperationSearchFilter();
        filter.setStockOperationUuid(stockOperation.getUuid());
        Result<StockOperationDTO> result = Context.getService(StockManagementService.class).findStockOperations(filter);
        return result.getData().isEmpty() ? null : result.getData().get(0);
    }

    public SyncTaskType setAccessTokenToSyncTaskType() {
        UgandaEMRHttpURLConnection httpURLConnection = new UgandaEMRHttpURLConnection();
        SyncTaskType syncTaskType = Context.getService(UgandaEMRSyncService.class).getSyncTaskTypeByUUID(EAFYA_STOCK_SYNC_TASK_UUID);
        Map results = null;
        if (syncTaskType.getTokenExpiryDate() == null
                || (syncTaskType.getTokenExpiryDate() != null && syncTaskType.getTokenExpiryDate().before(new Date()))) {

            String tokenAPI = Context.getAdministrationService().getGlobalProperty(MODULE_ID + ".erp.getToken");

            String username = syncTaskType.getUrlUserName();
            String password = syncTaskType.getUrlPassword();
            String url = syncTaskType.getUrl();
            try {
                results = httpURLConnection.getTokenFromServer(url + tokenAPI, username, password);
                String access_token = results.get("access_token").toString();
                String token_type = results.get("token_type").toString();
                String expires_in = results.get("expires_in").toString();
                String refresh_token = results.get("refresh_token").toString();
                syncTaskType.setUrlToken(access_token);
                syncTaskType.setTokenType(token_type);
                syncTaskType.setTokenRefreshKey(refresh_token);
                if (expires_in != null) {
                    syncTaskType.setTokenExpiryDate(addTimeToDate(0, -1, 0, Integer.parseInt(expires_in), new Date()));
                }
                Context.getService(UgandaEMRSyncService.class).saveSyncTaskType(syncTaskType);
            } catch (Exception e) {
                log.error(e);
            }
        }
        return syncTaskType;
    }

    private void processStockOperation(Map results, String operation) {
        StockManagementService stockManagementService = Context.getService(StockManagementService.class);
        StockOperationDTO stockOperationDTO = new StockOperationDTO();
        List items = (List) results.get("data");
        Location recieptLOcation = Context.getLocationService().getLocationByUuid(MAIN_STORE_LOCATION_UUID);
        StockSource stockSource = stockManagementService.getStockSourceByUuid(EAFYA_STOCK_SOURCE_UUID);
        Party partySource = stockManagementService.getPartyByStockSource(stockSource);
        Party partyDestination = stockManagementService.getPartyByLocation(recieptLOcation);
        stockOperationDTO.setOperationType(StockOperationType.RECEIPT);
        stockOperationDTO.setOperationTypeUuid(stockManagementService.getStockOperationTypeByType(StockOperationType.RECEIPT).getUuid());
        stockOperationDTO.setDateCreated(new Date());
        stockOperationDTO.setAtLocationUuid(recieptLOcation.getUuid());
        stockOperationDTO.setAtLocationName(recieptLOcation.getName());
        stockOperationDTO.setApprovalRequired(false);
        stockOperationDTO.setStockOperationItems(processStockOperationItems(items, stockSource));
        stockOperationDTO.setDestinationUuid(partyDestination.getUuid());
        stockOperationDTO.setDestinationName(partyDestination.getLocation().getName());
        stockOperationDTO.setSourceUuid(partySource.getUuid());
        stockOperationDTO.setSourceName(partySource.getStockSource().getName());
        stockOperationDTO.setRemarks("Received for  from eAFYA");
        stockOperationDTO.setLocked(true);
        stockOperationDTO.setOperationDate(new Date());
        stockOperationDTO.setResponsiblePersonUuid(Context.getAuthenticatedUser().getUuid());
        stockOperationDTO.setCreator(Context.getAuthenticatedUser().getUserId());
        stockOperationDTO.setStatus(StockOperationStatus.COMPLETED);
        stockOperationDTO.setCompletedBy(Context.getAuthenticatedUser().getUserId());
        stockOperationDTO.setCompletedDate(new Date());
        if (!stockOperationDTO.getStockOperationItems().isEmpty()) {
            this.stockOperation = stockManagementService.saveStockOperation(stockOperationDTO);
        }
    }

    private List<StockOperationItemDTO> processStockOperationItems(List itemReceived, StockSource stockSource) {
        unproccesedItems = new ArrayList<>();
        processedItems = new ArrayList<>();
        StockManagementService stockManagementService = Context.getService(StockManagementService.class);
        List<StockOperationItemDTO> stockOperationItemDTOS = new ArrayList<>();
        for (Object itemObject : itemReceived) {
            try {
                Map item = ((HashMap) itemObject);
                if (validStockItemFromERP(item)) {
                    try {
                        StockItem stockItem = stockManagementService.getStockItemByReference(stockSource, item.getOrDefault("product_id", null).toString());
                        Concept stockItemUoMConcept = getStockItemUOM(item.get("unit_of_measure").toString());

                        StockItemPackagingUOM stockItemPackagingUOM = null;
                        if (stockItem != null && stockItemUoMConcept != null) {
                            stockItemPackagingUOM = stockManagementService.getStockItemPackagingUOMByConcept(stockItem.getId(), stockItemUoMConcept.getConceptId());
                        }

                        if (stockItem != null && stockItemPackagingUOM != null) {
                            StockOperationItemDTO stockOperationItemDTO = new StockOperationItemDTO();

                            stockOperationItemDTO.setBatchNo(item.get("batch_number").toString());
                            stockOperationItemDTO.setQuantityReceived(BigDecimal.valueOf(Double.parseDouble(item.get("quantity_issued").toString())));
                            stockOperationItemDTO.setQuantity(BigDecimal.valueOf(Double.parseDouble(item.get("quantity_issued").toString())));
                            stockOperationItemDTO.setQuantityReceivedPackagingUOMFactor(stockItemPackagingUOM.getFactor());
                            stockOperationItemDTO.setQuantityReceivedPackagingUOMUuid(stockItemPackagingUOM.getUuid());
                            stockOperationItemDTO.setQuantityReceivedPackagingUOMUoMId(stockItemPackagingUOM.getId());
                            stockOperationItemDTO.setQuantityReceivedPackagingUOMName(stockItemPackagingUOM.getPackagingUom().getDisplayString());
                            if (!item.get("expiry_date").equals("") && stockItem.getHasExpiration()) {
                                stockOperationItemDTO.setHasExpiration(true);
                                stockOperationItemDTO.setExpiration(getDateFromString(item.get("expiry_date").toString(), "yyyy-MM-dd'T'HH:mm:ss.SSSX"));
                            } else {
                                stockOperationItemDTO.setHasExpiration(true);
                                stockOperationItemDTO.setExpiration(addTimeToDate(300, 0, 0, 0, new Date()));
                            }
                            stockOperationItemDTO.setStockItemId(stockItem.getId());
                            stockOperationItemDTO.setStockItemUuid(stockItem.getUuid());
                            stockOperationItemDTO.setStockItemName(stockItem.getCommonName());
                            stockOperationItemDTO.setCommonName(stockItem.getCommonName());
                            stockOperationItemDTO.setPackagingUoMId(stockItemPackagingUOM.getId());
                            stockOperationItemDTO.setStockItemPackagingUOMFactor(stockItemPackagingUOM.getFactor());
                            stockOperationItemDTO.setStockItemPackagingUOMUuid(stockItemPackagingUOM.getUuid());
                            stockOperationItemDTO.setStockItemPackagingUOMName(stockItemPackagingUOM.getPackagingUom().getDisplayString());
                            stockOperationItemDTO.setStockItemConceptId(stockItem.getConcept().getConceptId());
                            if (stockItem.getIsDrug()) {
                                stockOperationItemDTO.setStockItemDrugId(stockItem.getDrug().getDrugId());
                            }
                            stockOperationItemDTOS.add(stockOperationItemDTO);
                            processedItems.add(item);
                        } else {
                            unproccesedItems.add(item);
                        }
                    } catch (Exception exception) {
                        log.error(exception);
                    }
                } else {
                    unproccesedItems.add(item);
                }
            } catch (Exception exception) {
                log.error(exception);
            }
        }
        return stockOperationItemDTOS;
    }

    private Boolean validStockItemFromERP(Map item) {
        if (item.get("batch_number").equals("") || item.get("expiry_date").equals("") || item.get("quantity_issued").equals("") || item.get("unit_of_measure").equals("") || item.get("product_id").equals("")) {
            return false;
        }
        return true;
    }

    private Concept getStockItemUOM(String packageUnit) {
        ConceptService conceptService = Context.getConceptService();
        switch (packageUnit.toLowerCase()) {
            case "pieces":
                return conceptService.getConcept(PIECES);
            case "tablets":
            case "tab":
                return conceptService.getConcept(TABLETS);
            case "vial":
                return conceptService.getConcept(VIAL);
            case "capsule":
                return conceptService.getConcept(CAPSULE);
            case "packs":
                return conceptService.getConcept(PACKS);
            case "ampoule":
                return conceptService.getConcept(AMPOULE);
            case "bottle":
                return conceptService.getConcept(BOTTLE);
            case "litres":
                return conceptService.getConcept(LITERS);
            case "blister":
                return conceptService.getConcept(BLISTER);
            case "box":
                return conceptService.getConcept(BOX);
            case "tin":
                return conceptService.getConcept(TIN);
            case "cap":
                return conceptService.getConcept(CAP);
            case "gram":
                return conceptService.getConcept(GRAM);
            case "amule":
                return conceptService.getConcept(AMPULE);
            case "bar":
                return conceptService.getConcept(BAR);
            case "can":
                return conceptService.getConcept(CAN);
            case "kilogram":
                return conceptService.getConcept(KILOGRAM);
            case "tube":
                return conceptService.getConcept(TUBE);
            case "bag":
                return conceptService.getConcept(BAG);
            case "packet":
                return conceptService.getConcept(PACKET);
            case "pessary":
                return conceptService.getConcept(PESSARY);
            case "pack":
                return conceptService.getConcept(PACK);
            case "cylinder":
                return conceptService.getConcept(CYLINDER);
            case "cycle":
                return conceptService.getConcept(CYCLE);
            default:
                return null;
        }

    }

    public Date getDateFromString(String dateString, String format) {
        SimpleDateFormat dateFormat = new SimpleDateFormat(format);
        try {
            return dateFormat.parse(dateString);
        } catch (Exception e) {
            log.error(e);
        }
        return new Date();
    }

    private Date addTimeToDate(Integer days, Integer hours, Integer minutes, Integer seconds, Date currentDate) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(currentDate);
        if (seconds != null && seconds != 0) {
            calendar.add(Calendar.SECOND, seconds);
        }

        if (minutes != null && minutes != 0) {
            calendar.add(Calendar.MINUTE, minutes);
        }

        if (hours != null && hours != 0) {
            calendar.add(Calendar.HOUR_OF_DAY, hours);
        }

        if (days != null && days != 0) {
            calendar.add(Calendar.DAY_OF_MONTH, days);
        }
        return calendar.getTime();
    }

    private static boolean isInteger(String str) {
        try {
            Integer.parseInt(str);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private String getProviderAttributeByType(Set<ProviderAttribute> providerAttributes, ProviderAttributeType providerAttributeType) {
        for (ProviderAttribute providerAttribute : providerAttributes) {
            if (providerAttributeType.equals(providerAttribute.getAttributeType())) {
                return providerAttribute.getValue().toString();
            }
        }
        return null;
    }

    /**
     * Generates a list of drug orders formatted for export to another system.
     * The method collects active drug orders for a specified set of drugs and formats them into EAFYA-compatible JSON objects.
     * <p>
     * The process involves:
     * - Fetching the care setting, order type, and drug orders.
     * - Processing the drug orders and translating them to the required format.
     * - Adding clinic and provider information to the orders.
     * The result is a list of JSON objects representing patient orders with associated drug information.
     *
     * @param drugs A collection of drug concepts to filter the orders by.
     * @return A list of JSON objects representing patient orders with drug prescriptions.
     */
    public List<String> generateDrugOrderToOtherSystem(Collection<Concept> drugs) {
        // Initialize the list to hold the patient orders
        List<String> patientOrders = new ArrayList<>();

        // Retrieve the OrderService and CareSetting for the specific care setting (OPD)
        OrderService orderService = Context.getOrderService();
        CareSetting careSetting = orderService.getCareSettingByUuid(CARE_SETTING_UUID_OPD);

        // Initialize a list to hold unique encounters related to drug orders
        List<Encounter> drugOrderEncounters = new ArrayList<>();

        // Fetch the order type for drug orders
        OrderType orderType = orderService.getOrderTypeByUuid(ORDER_TYPE_DRUG_UUID);

        // Define the order search criteria for active drug orders within the care setting
        OrderSearchCriteria orderSearchCriteria = new OrderSearchCriteria(
                null,
                careSetting,
                drugs,
                Collections.singletonList(orderType),
                null,
                null,
                OpenmrsUtil.getLastMomentOfDay(new Date()),
                OpenmrsUtil.firstSecondOfDay(new Date()),
                false,
                null,
                null,
                Order.Action.NEW,
                Order.FulfillerStatus.IN_PROGRESS,
                true,
                true,
                true,
                false
        );

        // Fetch the orders matching the search criteria
        List<Order> orders = orderService.getOrders(orderSearchCriteria);

        List<Integer> encounterIds = extractEncounterIdFromSyncTasks(eAFYATaskListForToday);

        // Process orders and collect unique encounters
        for (Order order : orders) {
            // If the order is active and the encounter is not already processed, add it to the list

            if (order.isActive() && !drugOrderEncounters.contains(order.getEncounter()) && !encounterIds.contains(order.getEncounter().getEncounterId())) {
                drugOrderEncounters.add(order.getEncounter());
            }
        }

        // Iterate through each unique encounter and generate the corresponding patient order JSON
        for (Encounter encounter : drugOrderEncounters) {
            JSONObject patientOrder = new JSONObject();

            // Translate patient information and add to the JSON object
            patientOrder = translatePatientToEAFYAFormat(encounter.getPatient(), patientOrder);

            // Translate drug order information and add to the JSON object
            patientOrder = translateDrugOrderToEAFYAFormat(encounter.getOrders(), patientOrder);

            // Add clinic and provider information
            patientOrder = addClinicAndProviderInformation(encounter, patientOrder);

            // Ensure the JSON object contains valid prescription data and patient ID
            if (patientOrder.has("prescription") &&
                    !patientOrder.getJSONArray("prescription").isEmpty() &&
                    patientOrder.has("patient") &&
                    patientOrder.getJSONObject("patient").has("id")) {

                // Add valid patient order to the result list
                patientOrders.add(patientOrder.toString());
            }
        }

        // Return the list of patient orders
        return patientOrders;
    }


    /**
     * Extracts the encounter ID from a given input string.
     * <p>
     * The method looks for a pattern in the format "encounterId: <number>" and returns
     * the numeric part as a string. If the pattern is not found, it returns {@code null}.
     * </p>
     *
     * @param syncTasks the input string containing the encounter information
     * @return the extracted encounter ID as a string, or {@code null} if not found
     */
    public List<Integer> extractEncounterIdFromSyncTasks(List<SyncTask> syncTasks) {
        List<Integer> encounterIds = new ArrayList<>();
        for (SyncTask syncTask : syncTasks) {
            try {
                encounterIds.add(Integer.parseInt(syncTask.getSyncTask()));
            } catch (Exception e) {
                log.error(e);
            }
        }
        return encounterIds; // If no encounter ID is found
    }

    /**
     * Translates a set of OpenMRS drug orders into the EAFYA prescription format and adds them to the given patient order JSON object.
     * Each valid drug order is converted into a JSON object with standardized fields and added to a "prescription" array.
     * Only drug orders with a valid stock item reference are included.
     *
     * @param orders       A set of orders (possibly including drug orders).
     * @param patientOrder The patient-level JSON object to which prescription details will be added.
     * @return The updated patient order JSON object containing the "prescription" array.
     */
    private JSONObject translateDrugOrderToEAFYAFormat(Set<Order> orders, JSONObject patientOrder) {
        if (orders == null || orders.isEmpty()) {
            return patientOrder;
        }

        JSONArray prescriptionArray = new JSONArray();

        for (Order order : orders) {
            // Process only DrugOrder instances
            if (order instanceof DrugOrder) {
                DrugOrder drugOrder = (DrugOrder) order;

                // Attempt to retrieve reference code for the drug
                String drugReferenceCode = getPharmacology(getStockItemReferenceFromDrug(drugOrder.getDrug()));

                if (drugReferenceCode != null) {
                    JSONObject patientDrugOrder = new JSONObject();

                    // Add drug name
                    patientDrugOrder.put("drug_name",
                            drugOrder.getDrug() != null ? drugOrder.getDrug().getName() : "");

                    // Add reference ID
                    patientDrugOrder.put("drug_id", drugReferenceCode);

                    // Add dose (default to "" if null)
                    patientDrugOrder.put("dosage", drugOrder.getDose() != null ? drugOrder.getDose() : "");

                    // Add duration (default to "" if null)
                    patientDrugOrder.put("duration", drugOrder.getDuration() != null ? drugOrder.getDuration() : "");

                    // Add frequency (default to "" if null)
                    patientDrugOrder.put("frequency",
                            drugOrder.getFrequency() != null ? drugOrder.getFrequency().getName() : "");

                    // Add route (default to "" if null)
                    patientDrugOrder.put("route",
                            (drugOrder.getRoute() != null && drugOrder.getRoute().getName() != null)
                                    ? drugOrder.getRoute().getName().getName() : "");

                    // Append to prescription array
                    prescriptionArray.put(patientDrugOrder);
                }
            }
        }

        // Attach the prescription array to the JSON
        patientOrder.put("prescription", prescriptionArray);
        return patientOrder;
    }

    private String getPharmacology(String referenceCode) {

        if (referenceCode == null) {
            return null;
        }

        if (productCatelogList == null || productCatelogList.isEmpty()) {
            return null;
        }
        for (Object object : productCatelogList) {
            try {
                JSONObject jsonObject = new JSONObject(object.toString());

                if (jsonObject.has("product_id") &&
                        jsonObject.has("pharmacology_id") &&
                        referenceCode.equals(jsonObject.getString("product_id"))) {

                    return jsonObject.getString("pharmacology_id");
                }
            } catch (Exception e) {
                log.warn("Invalid object in productCatalogList: " + object, e);
            }
        }

        return null;
    }


    /**
     * Translates an OpenMRS Patient object into the EAFYA-compliant JSON structure.
     * Ensures that all fields are populated with non-null values, using empty strings where applicable.
     *
     * @param patient The OpenMRS patient object containing demographic and identifier information.
     * @param patientOrder A JSON object representing an existing patient order to which patient data will be added.
     * @return A JSONObject containing the patientOrder enriched with patient demographic and identifier data.
     */
    /**
     * Translates patient data into the EAFYA-compatible format for export.
     * Handles demographic details, identifiers, and address information, with null checks for missing data.
     * If the OPD identifier is valid and contains "UG-", patient demographics are added; otherwise, only OPD identifier is used.
     *
     * @param patient      The patient whose data is to be translated.
     * @param patientOrder The JSON object where the patient data will be added.
     * @return The updated JSON object with patient information.
     */
    /**
     * Translates patient data into the EAFYA format and attaches it to the provided patientOrder.
     * The method checks for the validity of the OPD number. If OPD number is null or doesn't contain "UG-",
     * it generates full patient details. Otherwise, it uses the OPD number for patient identification.
     *
     * @param patient      The patient whose data is being translated.
     * @param patientOrder The JSONObject to which the translated patient data will be added.
     * @return The updated patientOrder containing the patient data in EAFYA format.
     */
    private JSONObject translatePatientToEAFYAFormat(Patient patient, JSONObject patientOrder) {
        // Retrieve necessary services
        PatientService patientService = Context.getPatientService();

        // Retrieve patient identifiers
        PatientIdentifier opdNumber = patient.getPatientIdentifier(
                patientService.getPatientIdentifierTypeByUuid(OPD_IDENTIFIER_TYPE_UUID));
        PatientIdentifier artNo = patient.getPatientIdentifier(
                patientService.getPatientIdentifierTypeByUuid(HIV_CLINIC_IDENTIFIER_TYPE_UUID));
        PatientIdentifier openmrsId = patient.getPatientIdentifier(
                patientService.getPatientIdentifierTypeByUuid(OPENMRS_IDENTIFIER_TYPE_UUID));
        PatientIdentifier nationalId = patient.getPatientIdentifier(
                patientService.getPatientIdentifierTypeByUuid(NATIONAL_ID_IDENTIFIER_TYPE_UUID));

        // Initialize the patient JSON object
        JSONObject patientObject = new JSONObject();

        // Check if OPD number is null or does not contain "UG-"
        if (opdNumber == null || (opdNumber.getIdentifier() != null && !opdNumber.getIdentifier().contains("UG-"))) {
            // Full patient details when OPD number is invalid or missing
            patientObject.put("birth_date", patient.getBirthdate() != null ? patient.getBirthdate().toString() : "");
            patientObject.put("first_name", patient.getGivenName() != null ? patient.getGivenName() : "");
            patientObject.put("last_name", patient.getFamilyName() != null ? patient.getFamilyName() : "");
            patientObject.put("gender", convertGenderToFullWord(patient.getGender() != null ? patient.getGender() : ""));

            // Address information
            PersonAddress address = patient.getPersonAddress();
            patientObject.put("city", address != null && address.getCountyDistrict() != null ? address.getCountyDistrict() : "");
            patientObject.put("village", address != null && address.getAddress5() != null ? address.getAddress5() : "Not available");

            // Marital status
            PersonAttribute maritalStatus = patient.getAttribute(Context.getPersonService().getPersonAttributeTypeByUuid(MARITAL_STATUS_ATTRIBUTE_TYPE));
            patientObject.put("marital_status", (maritalStatus != null && maritalStatus.getValue() != null) ? maritalStatus.getValue() : "");

            // Phone number
            PersonAttribute phoneNo = patient.getAttribute(Context.getPersonService().getPersonAttributeTypeByUuid(PHONE_NO_ATTRIBUTE_TYPE));
            patientObject.put("phone_number", (phoneNo != null && phoneNo.getValue() != null) ? phoneNo.getValue() : "");

            // Identifiers: Priority given to ART No, then fallback to OPD number
            String patientId = "";
            if (artNo != null && artNo.getIdentifier() != null) {
                patientId = artNo.getIdentifier();  // Use ART number if available
            } else if (opdNumber != null && opdNumber.getIdentifier() != null) {
                patientId = opdNumber.getIdentifier();  // Use OPD number if ART is not available
            }
            patientObject.put("patient_id", patientId);
            patientObject.put("id", patientId);

            // National ID and internal patient ID
            patientObject.put("id_no", nationalId != null && nationalId.getIdentifier() != null ? nationalId.getIdentifier() : "");
            patientObject.put("internal_patient_id", openmrsId != null && openmrsId.getIdentifier() != null ? openmrsId.getIdentifier() : "");
        } else {
            // If OPD number is valid and contains "UG-", use only OPD identifier for patient_id
            patientObject.put("patient_id", opdNumber.getIdentifier() != null ? opdNumber.getIdentifier() : "");
            patientObject.put("id", opdNumber.getIdentifier() != null ? opdNumber.getIdentifier() : "");
            patientObject.put("internal_patient_id", openmrsId != null && openmrsId.getIdentifier() != null ? openmrsId.getIdentifier() : "");
        }

        // Attach the patient object to the patient order and return
        patientOrder.put("patient", patientObject);
        return patientOrder;
    }

    /**
     * Converts a single-character gender code to its full word equivalent.
     *
     * @param gender A string representing gender, typically "M" for male or "F" for female.
     * @return "Male" if input is "M", "Female" if input is "F", or the original input if null or unrecognized.
     */
    private String convertGenderToFullWord(String gender) {
        if (gender == null) {
            return null;
        }

        switch (gender) {
            case "M":
                return "Male";
            case "F":
                return "Female";
            default:
                return gender;
        }
    }


    /**
     * Adds clinic ID and provider-specific EAFYA ID information to the given JSON object
     * based on the details of the provided encounter.
     *
     * @param encounter  The encounter containing metadata about the provider.
     * @param orderObject The JSON object to which clinic and provider information will be added.
     * @return The updated JSON object with clinic and provider EAFYA identifiers.
     */
    /**
     * Adds clinic ID and provider-specific EAFYA ID information to the given JSON object
     * based on the details of the provided encounter.
     *
     * @param encounter    The encounter containing metadata about the provider.
     * @param patientOrder The JSON object to which clinic and provider information will be added.
     * @return The updated JSON object with clinic and provider EAFYA identifiers.
     * @throws IllegalStateException if either the clinic ID or provider EAFYA ID is missing.
     */
    private JSONObject addClinicAndProviderInformation(Encounter encounter, JSONObject patientOrder) {
        // Retrieve the provider attribute type used for the EAFYA ID
        ProviderAttributeType providerAttributeType = Objects.requireNonNull(
                Context.getProviderService().getProviderAttributeTypeByUuid("d376f27c-cb93-45b4-be0a-6be88c520233"),
                "ProviderAttributeType (EAFYA ID) is required"
        );

        // Retrieve the clinic ID from global properties
        String clinicId = Context.getAdministrationService()
                .getGlobalProperty(MODULE_ID + ".eafya.clinicid");

        // Validate that clinic ID is not null or blank
        if (clinicId == null || clinicId.trim().isEmpty()) {
            throw new IllegalStateException("Clinic ID global property (" + MODULE_ID + ".eafya.clinicid) is not configured.");
        }

        // Find the provider linked to the encounter's creator
        Provider provider = fetchProviderForUser(encounter.getCreator().getUserId());

        // Extract the EAFYA ID from the provider attributes
        String eafyaId = getProviderAttributeByType(provider.getAttributes(), providerAttributeType);

        // Validate that provider EAFYA ID is not null or blank
        if (eafyaId == null || eafyaId.trim().isEmpty()) {
            throw new IllegalStateException("Provider EAFYA ID attribute is missing for provider: " + provider.getName());
        }

        // Add clinic ID and provider EAFYA ID to the JSON object
        patientOrder.put("clinic_id", clinicId);
        patientOrder.put("created_by_id", eafyaId);
        patientOrder.put("encounter_id", encounter.getEncounterId());

        return patientOrder;
    }


    /**
     * Retrieves the first provider associated with a given encounter under a specific encounter role.
     *
     * @param encounter The encounter from which to retrieve the provider.
     * @return The first matching Provider if available; otherwise, null.
     */
    public Provider getProviderFromEncounter(Encounter encounter) {
        // Retrieve the specified encounter role using its UUID
        EncounterRole encounterRole = Context.getEncounterService().getEncounterRoleByUuid(ENCOUNTER_ROLE);

        // Get the providers assigned to the encounter under the specified role
        Set<Provider> providers = encounter.getProvidersByRole(encounterRole);

        // Return the first provider if available, otherwise return null
        return providers.stream().filter(provider -> !provider.getRetired()).findFirst().orElse(null);
    }


    private String getStockItemReferenceFromDrug(Drug drug) {
        List<StockItem> stockItem = Context.getService(StockManagementService.class).getStockItemByDrug(drug.getDrugId());
        if (!stockItem.isEmpty()) {
            List<StockItemReference> stockItemReferences = stockItem.get(0).getReferences().stream().filter(reference -> reference.getReferenceSource().getUuid().equals("9babcc02-fc0b-11ef-ab84-28977ca9db4b")).collect(Collectors.toList());
            if (!stockItemReferences.isEmpty()) {
                return stockItemReferences.get(0).getStockReferenceCode();
            }
        }
        return null;
    }

    /**
     * Sends prescription data to an external system (eAFYA) by:
     * - Retrieving drug orders based on specific concepts
     * - Matching each drug order to a patient
     * - Posting each prescription to the external system
     * - Updating the patient's OPD number based on the response
     */
    public void sendPrescription() {
        // Retrieve services
        UgandaEMRSyncService syncService = Context.getService(UgandaEMRSyncService.class);
        PatientService patientService = Context.getPatientService();
        UgandaEMRHttpURLConnection httpConnection = new UgandaEMRHttpURLConnection();

        // Fetch SyncTaskType by its configured UUID
        SyncTaskType syncTaskType = syncService.getSyncTaskTypeByUUID("8ca0ffd0-0fb0-11f0-9e19-da924fd23489");
        if (syncTaskType == null) {
            log.error("SyncTaskType with UUID '8ca0ffd0-0fb0-11f0-9e19-da924fd23489' not found.");
            return;
        }

        // Construct the full endpoint URL
        String apiPath = Context.getAdministrationService().getGlobalProperty(MODULE_ID + ".eafya.SendPrescription");
        String url = syncTaskType.getUrl() + apiPath;

        // Load the eAFYA product catalog to map drugs
        productCatelogList = getProductCatalogFromEAFYA(syncTaskType);
        // Lists of eAFYA Tasks logs generated today
        eAFYATaskListForToday = getSyncTasksByType(syncTaskType, OpenmrsUtil.firstSecondOfDay(new Date()), OpenmrsUtil.getLastMomentOfDay(new Date()));

        if (productCatelogList == null || productCatelogList.isEmpty()) {
            log.warn("Product catalog from eAFYA is empty or unavailable.");
            return;
        }

        // Parse configured concept IDs
        String[] conceptIdArray = syncTaskType.getDataTypeId() != null
                ? syncTaskType.getDataTypeId().split(",")
                : new String[0];

        List<Concept> concepts = Arrays.stream(conceptIdArray)
                .map(Context.getConceptService()::getConcept)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

        // Generate prescription orders
        List<String> drugOrders = generateDrugOrderToOtherSystem(concepts);


        try {
            for (String drugOrderString : drugOrders) {
                // Send prescription via POST
                Map<String, Object> response = httpConnection.sendPostBy(
                        url,
                        syncTaskType.getUrlUserName(),
                        syncTaskType.getUrlPassword(),
                        null,
                        drugOrderString,
                        false
                );


                int responseCode = response.get("responseCode") instanceof Integer
                        ? (int) response.get("responseCode")
                        : Integer.parseInt(response.get("responseCode").toString());

                if (responseCode == 200 || responseCode == 201) {
                    String internalPatientId = new JSONObject(drugOrderString).optString("internal_patient_id", null);
                    String externalPatientId = extractPatientIdFromResponse(response);

                    if (internalPatientId != null && !externalPatientId.isEmpty()) {
                        updatePatientOPDNumber(internalPatientId, externalPatientId);
                    }

                    // Log successful sync
                    logTransaction(syncTaskType, responseCode, null, new JSONObject(drugOrderString).get("encounter_id").toString(), "Patient: " + externalPatientId + "'s Prescription has been created in eAFYA. eAFYA Server responded back with message: (" + response.get("responseMessage").toString() + ")", new Date(), url, false, false);
                    log.info(String.format("Prescription for patient %s synced successfully. External ID: %s",
                            internalPatientId, externalPatientId));
                } else {
                    // Log failure
                    log.error("Failed to sync prescription. Response code: " + responseCode);
                    logTransaction(syncTaskType, responseCode, null, "Failed Prescription Sync",
                            response.get("responseMessage").toString(), new Date(), url, false, false);
                }
            }
        } catch (Exception e) {
            log.error("Error while syncing prescription data: ", e);
        }
    }

    @Override
    public List<Map<String, String>> generateAndSyncBulkViralLoadRequest() {
        List<Map<String, String>> responses = new ArrayList<>();
        UgandaEMRHttpURLConnection httpConnection = new UgandaEMRHttpURLConnection();
        UgandaEMRSyncService syncService = Context.getService(UgandaEMRSyncService.class);
        List<Order> orders;

        // Check internet connectivity
        if (!httpConnection.isConnectionAvailable()) {
            Map<String, String> noConnectionResponse = new HashMap<>();
            noConnectionResponse.put("message", "No internet connection. Unable to send orders to CPHL.");
            responses.add(noConnectionResponse);
            return responses;
        }

        // Attempt to fetch orders
        try {
            orders = getOrders();
        } catch (IOException | ParseException e) {
            log.error("Error retrieving orders", e);
            Map<String, String> errorResponse = new HashMap<>();
            errorResponse.put("message", "Error retrieving orders: " + e.getMessage());
            responses.add(errorResponse);
            return responses;
        }
        // Process each order
        for (Order order : orders) {
            try {
                SyncTask syncTask = sendSingleViralLoadOrder(order);
                // Convert SyncTask to Map for compatibility with existing bulk API
                Map<String, String> responseMap = new HashMap<>();
                responseMap.put("accessionNumber", syncTask.getSyncTask());
                responseMap.put("statusCode", String.valueOf(syncTask.getStatusCode()));
                responseMap.put("status", syncTask.getStatus());
                responseMap.put("responseCode", String.valueOf(syncTask.getStatusCode()));
                responseMap.put("responseMessage", syncTask.getStatus());
                responses.add(responseMap);
            } catch (UgandaEMRSyncException e) {
                // Add error response for this order
                Map<String, String> errorResponse = new HashMap<>();
                errorResponse.put("message", "Failed to sync order " + order.getAccessionNumber() + ": " + e.getMessage());
                errorResponse.put("statusCode", "500");
                responses.add(errorResponse);
            }
        }

        return responses;
    }


    /**
     * Builds the FHIR JSON payload used to request lab results from CPHL for a sample.
     *
     * @param healthCenterCode  the sending facility code
     * @param patientIdentifier the patient identifier value to include in the request
     * @param sampleIdentifier  the sample/accession identifier used to query results
     * @param conceptMaps       concept mappings used to populate coding/mapping fields (e.g., UNHLS mappings)
     * @return map containing generated payload values; expected key "json" holds the final request body
     */
    private Map<String, String> generateVLFHIRResultRequestBody(String healthCenterCode, String patientIdentifier, String sampleIdentifier, List<ConceptMap> conceptMaps) {

        Map<String, String> jsonMap = new HashMap<>();

        String codingJson = buildCodingArray(conceptMaps);

        String filledJsonFile = String.format(org.openmrs.module.ugandaemrsync.server.SyncConstant.VL_RECEIVE_RESULT_FHIR_JSON_STRING, healthCenterCode, codingJson, patientIdentifier, sampleIdentifier);

        jsonMap.put("json", filledJsonFile);
        return jsonMap;
    }


    private String buildCodingArray(List<ConceptMap> conceptMaps) {
        if (conceptMaps == null || conceptMaps.isEmpty()) {
            return "";
        }

        return conceptMaps.stream()
                .filter(cm -> !cm.getConceptReferenceTerm().getRetired())
                .map(this::toCodingJson)
                .collect(Collectors.joining(","));
    }

    private String toCodingJson(ConceptMap conceptMap) {
        ConceptReferenceTerm term = conceptMap.getConceptReferenceTerm();
        ConceptSource source = term.getConceptSource();

        String system;

        if ("UNHLS".equalsIgnoreCase(source.getName())
                || "UNHLS".equalsIgnoreCase(source.getHl7Code())) {
            system = "http://cphl.go.ug/fhir";
        } else if (StringUtils.isNotBlank(source.getHl7Code())) {
            system = source.getHl7Code();
        } else {
            system = source.getName();
        }

        return String.format(
                "{ \"system\": \"%s\", \"code\": \"%s\", \"display\": \"%s\" }",
                escape(system),
                escape(term.getCode()),
                escape(term.getName())
        );
    }

    private String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"");
    }


    @Override
    public SyncTask sendSingleViralLoadOrder(Order order) throws UgandaEMRSyncException {
        if (order == null || order.getAccessionNumber() == null) {
            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.VALIDATION_ERROR,
                    "Invalid order: null accession number"
            );
        }

        UgandaEMRHttpURLConnection connection = new UgandaEMRHttpURLConnection();
        UgandaEMRSyncService ugandaEMRSyncService = Context.getService(UgandaEMRSyncService.class);
        SyncTaskType syncTaskType = ugandaEMRSyncService.getSyncTaskTypeByUUID(VIRAL_LOAD_SYNC_TYPE_UUID);

        // Check connection - throw instead of returning error Map
        if (!connection.isConnectionAvailable()) {
            String message = "No Internet Connection to send order: " + order.getAccessionNumber();
            logTransaction(syncTaskType, 503, message, order.getAccessionNumber(),
                    message, new Date(), syncTaskType.getUrl(), false, false);
            SyncTask task = getLatestSyncTask(order.getAccessionNumber(), syncTaskType);
            if (task != null) {
                return task;
            }
            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.CONNECTION_FAILED,
                    message
            );
        }

        // Check if already synced - return existing SyncTask
        SyncTask existingTask = getLatestSyncTask(order.getAccessionNumber(), syncTaskType);
        if (existingTask != null && isSuccessStatusCode(existingTask.getStatusCode())) {
            return existingTask;
        }

        // Validate barcode
        if (!isValidCPHLBarCode(order.getAccessionNumber())) {
            String message = String.format("Order: %s does not have valid bar code.", order.getAccessionNumber());
            logTransaction(syncTaskType, 400, message, order.getAccessionNumber(),
                    message, new Date(), syncTaskType.getUrl(), false, false);
            SyncTask task = getLatestSyncTask(order.getAccessionNumber(), syncTaskType);
            if (task != null) {
                return task;
            }
            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.VALIDATION_ERROR,
                    message
            );
        }

        // Process payload
        String payload = processResourceFromOrder(order);
        if (payload == null) {
            String error = "Failed to process order payload: " + order.getAccessionNumber();
            logTransaction(syncTaskType, 500, error, order.getAccessionNumber(),
                    error, new Date(), syncTaskType.getUrl(), false, false);
            SyncTask task = getLatestSyncTask(order.getAccessionNumber(), syncTaskType);
            if (task != null) {
                return task;
            }
            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.SYNC_FAILED,
                    error
            );
        }

        // Validate FHIR bundle
        if (!validateTestFHIRBundle(payload, order.getConcept().getUuid())) {
            String message = String.format(
                    "Order: %s is not valid due to missing %s in the required field",
                    order.getAccessionNumber(),
                    getMissingVLFHIRCodesAsString(payload, order.getConcept().getUuid())
            );
            logTransaction(syncTaskType, 400, message, order.getAccessionNumber(),
                    message, new Date(), syncTaskType.getUrl(), false, false);
            SyncTask task = getLatestSyncTask(order.getAccessionNumber(), syncTaskType);
            if (task != null) {
                return task;
            }
            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.VALIDATION_ERROR,
                    message
            );
        }

        // Send to CPHL
        return sendViralLoadToCPHL(syncTaskType, payload, connection, order);
    }


    @Override
    public Map requestLabResult(Order order, SyncTask syncTask) {
        final String correlationId = UUID.randomUUID().toString();

        Map<String, Object> logContext = new HashMap<>();
        logContext.put("correlationId", correlationId);
        logContext.put("orderUuid", order != null ? order.getUuid() : "null");
        logContext.put("syncTaskId", syncTask != null ? syncTask.getSyncTask() : "null");

        syncLogger.info("Starting lab result request", logContext);

        Map<String, Object> response = new HashMap<>();
        UgandaEMRHttpURLConnection connection = new UgandaEMRHttpURLConnection();

        if (!connection.isConnectionAvailable()) {
            String message = "No Internet Connection to send order " + safeAccession(order);
            syncLogger.logValidationError("connectionCheck", safeAccession(order), message);
            response.put("responseMessage", message);
            return response;
        }

        Order resolvedOrder = resolveOrder(order, syncTask, response);
        if (resolvedOrder == null) {
            syncLogger.logValidationError("orderResolution", "null", "Failed to resolve order from sync task");
            return response;
        }

        Map<String, String> requestPayload = buildRequestPayload(resolvedOrder, syncTask);
        if (requestPayload == null) {
            String message = "Failed to generate request payload";
            syncLogger.logValidationError("payloadGeneration", resolvedOrder.getAccessionNumber(), message);
            response.put("responseMessage", message);
            return response;
        }

        SyncTaskType syncTaskType = getSyncTaskTypeByUUID(VIRAL_LOAD_RESULT_PULL_TYPE_UUID);

        try {
            // Use circuit breaker and retry logic for external API call
            Map<String, Object> results = connection.executeWithCircuitBreaker(
                    "CPHL",
                    syncTaskType.getUrl(),
                    () -> sendRequestWithRetry(connection, syncTaskType, requestPayload, resolvedOrder, correlationId, syncLogger)
            );

            if (results.isEmpty()) {
                syncLogger.logValidationError("emptyResponse", resolvedOrder.getAccessionNumber(), "External service returned empty response");
                return response;
            }

            processResults(results, resolvedOrder, syncTask, syncTaskType, response);

            Map<String, Object> successContext = new HashMap<>();
            successContext.put("correlationId", correlationId);
            successContext.put("accessionNumber", resolvedOrder.getAccessionNumber());
            syncLogger.info("Lab result request completed successfully", successContext);

        } catch (Exception e) {
            String message = String.format("Failed to request lab result: %s", e.getMessage());
            syncLogger.logValidationError("externalServiceCall", resolvedOrder.getAccessionNumber(), message);
            response.put("responseMessage", message);
        }

        return response;
    }


    private Map<String, String> buildRequestPayload(Order order, SyncTask syncTask) {
        List<ConceptMap> unhlsMappings = order.getConcept()
                .getConceptMappings()
                .stream()
                .filter(cm -> "UNHLS".equals(
                        cm.getConceptReferenceTerm()
                                .getConceptSource()
                                .getHl7Code()))
                .collect(Collectors.toList());

        return generateVLFHIRResultRequestBody(getHealthCenterCode(), getPatientIdentifier(order.getEncounter().getPatient(), PATIENT_IDENTIFIER_TYPE + "," + EID_IDENTIFIER_TYPE), String.valueOf(syncTask.getSyncTask()), unhlsMappings);
    }

    private Map<String, Object> sendRequest(UgandaEMRHttpURLConnection connection, SyncTaskType syncTaskType, Map<String, String> payload, Order order, Map<String, Object> response) {

        int maxAttempts = 3;
        int attempt = 0;
        long baseDelay = 1000; // 1 second

        while (attempt < maxAttempts) {
            attempt++;
            try {
                Map<String, Object> result = connection.sendPostBy(
                        syncTaskType.getUrl(),
                        syncTaskType.getUrlUserName(),
                        syncTaskType.getUrlPassword(),
                        "",
                        payload.get("json").toString(),
                        false
                );

                if (attempt > 1) {
                    log.info(String.format("Request succeeded on attempt %d for order %s", attempt, safeAccession(order)));
                }

                return result;

            } catch (Exception e) {
                log.warn(String.format("Request attempt %d failed for order %s: %s", attempt, safeAccession(order), e.getMessage()));

                // Log transaction for failed attempt
                logTransaction(syncTaskType, 500, e.getMessage(),
                              safeAccession(order), e.getMessage(),
                              new Date(), syncTaskType.getUrl(), false, false);

                if (attempt >= maxAttempts) {
                    log.error(String.format("All %d attempts failed for order %s", maxAttempts, safeAccession(order)), e);
                    response.put("responseMessage",
                               "Failed after " + maxAttempts + " attempts: " + e.getMessage());
                    return Collections.emptyMap();
                }

                // Exponential backoff
                try {
                    long delay = baseDelay * (1L << (attempt - 1)); // 2^(attempt-1) * baseDelay
                    log.info(String.format("Retrying in %d ms for order %s", delay, safeAccession(order)));
                    Thread.sleep(delay);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    log.error(String.format("Retry interrupted for order %s", safeAccession(order)));
                    response.put("responseMessage", "Request interrupted: " + ie.getMessage());
                    return Collections.emptyMap();
                }
            }
        }

        return Collections.emptyMap();
    }

    /**
     * Enhanced request method with retry logic and circuit breaker protection
     * Uses the new infrastructure improvements for better resilience.
     */
    private Map<String, Object> sendRequestWithRetry(UgandaEMRHttpURLConnection connection,
                                                      SyncTaskType syncTaskType,
                                                      Map<String, String> payload,
                                                      Order order,
                                                      String correlationId,
                                                      SyncLogger logger) throws Exception {

        Map<String, Object> logContext = new HashMap<>();
        logContext.put("correlationId", correlationId);
        logContext.put("url", syncTaskType.getUrl());
        logContext.put("accessionNumber", safeAccession(order));

        syncLogger.info("Starting external API call with retry logic", logContext);

        try {
            // Use the new sendPostWithRetry method which includes retry logic and better error handling
            Map<String, Object> result = connection.sendPostWithRetry(
                    syncTaskType.getUrl(),
                    payload.get("json").toString(),
                    syncTaskType.getUrlUserName(),
                    syncTaskType.getUrlPassword(),
                    "application/json",
                    "requestLabResult"
            );

            Map<String, Object> successContext = new HashMap<>();
            successContext.put("correlationId", correlationId);
            successContext.put("responseCode", result.get("responseCode"));
            successContext.put("accessionNumber", safeAccession(order));

            syncLogger.info("External API call successful", successContext);

            return result;

        } catch (Exception e) {
            Map<String, Object> errorContext = new HashMap<>();
            errorContext.put("url", syncTaskType.getUrl());
            errorContext.put("accessionNumber", safeAccession(order));

            syncLogger.logValidationError("externalAPI", errorContext,
                    String.format("External API call failed: %s", e.getMessage()));

            // Log transaction for failure
            logTransaction(syncTaskType, 500, e.getMessage(),
                          safeAccession(order), e.getMessage(),
                          new Date(), syncTaskType.getUrl(), false, false);

            throw new UgandaEMRSyncException(
                    UgandaEMRSyncException.ErrorCode.EXTERNAL_SERVICE_UNAVAILABLE,
                    String.format("Failed to call external service for order %s: %s",
                                safeAccession(order), e.getMessage()),
                    e
            );
        }
    }

    private void processResults(Map<String, Object> results, Order order, SyncTask syncTask, SyncTaskType syncTaskType, Map<String, Object> response) {

        Integer responseCode = parseInt(results.get("responseCode"));
        String responseMessage = String.valueOf(results.get("responseMessage"));

        response.put("responseMessage", responseMessage);

        if (responseCode == null || responseCode < 200 || responseCode > 299) {
            String message = String.format("CPHL server response for order %s: %s", order.getAccessionNumber(), responseMessage);

            logTransaction(syncTaskType, responseCode != null ? responseCode : 500, message, order.getAccessionNumber(), message, new Date(), syncTaskType.getUrl(), false, false);

            response.put("responseMessage", message);
            return;
        }

        if (results.get("resourceType").toString().equals("Event")) {
            processResultsEventResourceType(results, syncTaskType, order, response, syncTask);
        } else if ((results.get("resourceType").toString().equals("Bundle"))) {

            processResultsBundleResourceType(results, order, syncTaskType, syncTask, responseCode);
        }
    }

    private void processResultsEventResourceType(Map<String, Object> results, SyncTaskType syncTaskType, Order order, Map<String, Object> response, SyncTask syncTask) {
        Integer responseCode = parseInt(results.get("responseCode"));
        String responseMessage = String.valueOf(results.get("responseMessage"));

        if (results.containsKey("status") && "pending".equals(results.get("status"))) {
            String message = String.format("CPHL response: Results for order %s are pending", order.getAccessionNumber());

            logTransaction(syncTaskType, responseCode, message, order.getAccessionNumber(), message, new Date(), syncTaskType.getUrl(), false, false);

            response.put("responseMessage", message);
            return;
        }


        Map reasonReference = (Map) results.get("reasonReference");
        List<Map> labResults = (List<Map>) reasonReference.get("result");

        if (labResults == null || labResults.isEmpty()) {
            response.put("responseMessage", "No lab results returned");
            return;
        }

        Map firstResult = labResults.get(0);
        Object qualitative = firstResult.get("valueString");
        Object quantitative = firstResult.get("valueInteger");

        try {
            if (isViralLoad(order) && qualitative != null && quantitative != null) {
                addVLToEncounter(qualitative.toString(), quantitative.toString(), order.getEncounter().getEncounterDatetime().toString(), order.getEncounter(), order);
            } else if (isEID(order) && qualitative != null) {
                addEIDToEncounter(qualitative.toString(), order.getEncounter(), order);
            } else {
                throw new IllegalStateException("Invalid or incomplete lab result");
            }

            completeSyncTask(order, syncTask, syncTaskType, responseCode, qualitative.toString());
        } catch (Exception e) {
            log.error("Failed to add results to encounter", e);
            logTransaction(syncTaskType, 500, e.getMessage(), safeAccession(order), e.getMessage(), new Date(), syncTaskType.getUrl(), false, false);
            response.put("responseMessage", e.getMessage());
        }
    }

    private void processResultsBundleResourceType(Map<String, Object> results, Order order,
                                                  SyncTaskType syncTaskType, SyncTask syncTask, Integer responseCode) {
        try {
            String resultsString = new ObjectMapper().writeValueAsString(results);
            List<Encounter> encounters = addTestResultsToEncounter(resultsString, order);

            // Complete orders and get result summary
            EncounterCompletionResult completionResult = completeOrdersForEncounter(encounters);

            // Smart sync task completion: Only complete when ALL tests on encounter have results
            if (!completionResult.resultedOrders.isEmpty() && !completionResult.hasOrdersWithoutResults) {
                // All tests on the encounter have results - complete ALL related sync tasks
                completeAllSyncTasksForEncounter(encounters, syncTaskType, responseCode, completionResult.resultSummary);
            } else {
                // Partial results - log but don't complete sync tasks
                String message = String.format("Partial results provided for encounter. Completed: %d, Pending: %d. Results: %s",
                        completionResult.resultedOrders.size(), completionResult.allActiveOrders.size() - completionResult.resultedOrders.size(), completionResult.resultSummary);

                log.info(String.format("Partial results for encounter: %s", message));
                logTransaction(syncTaskType, responseCode, message, safeAccession(order), message,
                        new Date(), syncTaskType.getUrl(), false, false);
            }

        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Completes orders for the given encounters and returns completion status.
     * This method processes all orders on the encounters, completes those that have results,
     * and provides detailed status information.
     *
     * @param encounters List of encounters to process
     * @return EncounterCompletionResult containing completion status and summary
     */
    @Override
    public EncounterCompletionResult completeOrdersForEncounter(List<Encounter> encounters) {
        StringBuilder resultsLog = new StringBuilder();
        Set<Order> resultedOrders = new HashSet<>();
        Set<Order> allActiveOrders = new HashSet<>();
        boolean hasOrdersWithoutResults = false;

        // First pass: Analyze all orders on the encounters
        for (Encounter encounter : encounters) {
            for (Order encounterOrder : encounter.getOrders()) {
                if (encounterOrder == null) {
                    continue;
                }

                // Track all active orders on the encounter
                if (encounterOrder.isActive()) {
                    allActiveOrders.add(encounterOrder);
                }

                if (resultsEnteredOnEncounter(encounterOrder)) {
                    resultedOrders.add(encounterOrder);
                    appendOrderResults(resultsLog, encounter, encounterOrder);
                } else if (encounterOrder.isActive()) {
                    hasOrdersWithoutResults = true;
                }
            }
        }

        String resultSummary = resultsLog.toString();

        // Complete individual orders that have results using SQL-based approach (no duplication)
        for (Order resultedOrder : resultedOrders.stream().filter(Order::isActive).collect(Collectors.toList())) {
            if (resultedOrder.isActive()) {
                Context.getOrderService().updateOrderFulfillerStatus(
                        resultedOrder,
                        Order.FulfillerStatus.COMPLETED,
                        resultSummary
                );

                // Use SQL to close order without creating duplicate
                closeOrderWithoutDuplication(resultedOrder);
            }
        }

        return new EncounterCompletionResult(resultedOrders, allActiveOrders, hasOrdersWithoutResults, resultSummary);
    }

    /**
     * Closes an order using direct SQL update to avoid creating duplicate orders.
     * This method updates the date_stopped field directly in the database
     * without calling discontinueOrder() which creates a new stop order.
     *
     * @param order the order to close
     */
    private void closeOrderWithoutDuplication(Order order) {
        try {
            if (order == null || order.getOrderId() == null) {
                log.warn(String.format("Cannot close order: order or order ID is null"));
                return;
            }

            // Use SQL to directly update the order's date_stopped field
            String sql = String.format(
                "UPDATE orders SET date_stopped = '%s' WHERE order_id = %d",
                new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()),
                order.getOrderId()
            );

            Context.getAdministrationService().executeSQL(sql, false);

            log.info(String.format("Closed order %s using SQL (no duplication)", order.getAccessionNumber()));

        } catch (Exception e) {
            log.error(String.format("Failed to close order %s using SQL", order.getAccessionNumber()), e);
            // Fallback to traditional method if SQL fails
            try {
                Context.getOrderService().discontinueOrder(
                    order,
                    "Completed",
                    new Date(),
                    order.getOrderer(),
                    order.getEncounter()
                );
            } catch (Exception fallbackException) {
                log.error("Fallback to discontinueOrder also failed", fallbackException);
            }
        }
    }

    private void appendOrderResults(StringBuilder resultsLog, Encounter encounter, Order order) {
        for (Obs obs : encounter.getAllObs(false)) {
            if (obs.getOrder() != null && obs.getOrder().equals(order)) {
                appendObsResult(resultsLog, obs);
            }
        }
    }

    private void appendObsResult(StringBuilder resultsLog, Obs obs) {
        if (obs == null) {
            return;
        }

        if (obs.isObsGrouping()) {
            if (obs.getGroupMembers() != null) {
                for (Obs member : obs.getGroupMembers()) {
                    appendObsResult(resultsLog, member);
                }
            }
            return;
        }

        String value = obs.getValueAsString(Locale.ENGLISH);
        if (value == null || value.trim().isEmpty()) {
            return;
        }

        if (resultsLog.length() > 0) {
            resultsLog.append(", ");
        }

        String conceptName = obs.getConcept() != null
                ? obs.getConcept().getDisplayString()
                : "Unknown Result";

        resultsLog.append(conceptName).append(": ").append(value);
    }


    private void completeSyncTask(Order order, SyncTask syncTask, SyncTaskType syncTaskType, Integer responseCode, String resultValue) {

        syncTask.setActionCompleted(true);
        saveSyncTask(syncTask);

        logTransaction(syncTaskType, responseCode, resultValue, order.getAccessionNumber(), resultValue, new Date(), syncTaskType.getUrl(), false, false);

        try {
            Context.getOrderService().updateOrderFulfillerStatus(order, Order.FulfillerStatus.COMPLETED, resultValue);
            closeOrderWithoutDuplication(order);
        } catch (Exception e) {
            log.error("Failed to complete order", e);
        }
    }

    /**
     * Completes ALL sync tasks for orders on the given encounters when all expected results are present.
     * This ensures that sync tasks are only marked as completed when the entire encounter's test results are available.
     *
     * @param encounters List of encounters that received results
     * @param syncTaskType The sync task type
     * @param responseCode HTTP response code
     * @param resultValue Summary of results
     */
    private void completeAllSyncTasksForEncounter(List<Encounter> encounters, SyncTaskType syncTaskType,
                                                   Integer responseCode, String resultValue) {
        Set<SyncTask> completedSyncTasks = new HashSet<>();
        Set<String> processedAccessionNumbers = new HashSet<>();

        for (Encounter encounter : encounters) {
            for (Order encounterOrder : encounter.getOrders()) {
                if (encounterOrder == null || !encounterOrder.isActive()) {
                    continue;
                }

                String accessionNumber = encounterOrder.getAccessionNumber();
                if (accessionNumber == null || processedAccessionNumbers.contains(accessionNumber)) {
                    continue;
                }

                processedAccessionNumbers.add(accessionNumber);

                // Find all sync tasks for this order's accession number
                List<SyncTask> syncTasks = getSyncTasksBySyncTaskId(accessionNumber).stream()
                        .filter(task -> task.getSyncTaskType().equals(syncTaskType))
                        .collect(Collectors.toList());

                // Complete all applicable sync tasks
                for (SyncTask task : syncTasks) {
                    if (task.getRequireAction() && !task.getActionCompleted()) {
                        task.setActionCompleted(true);
                        saveSyncTask(task);
                        completedSyncTasks.add(task);

                        logTransaction(syncTaskType, responseCode, resultValue, accessionNumber,
                                      resultValue, new Date(), syncTaskType.getUrl(), false, false);

                        log.info(String.format("Completed sync task for order %s (all encounter results complete)",
                                             accessionNumber));
                    }
                }
            }
        }

        if (!completedSyncTasks.isEmpty()) {
            log.info(String.format("Completed %d sync tasks for encounter (all tests resulted)", completedSyncTasks.size()));
        }
    }


    private Order resolveOrder(Order order, SyncTask syncTask, Map<String, Object> response) {
        if (order != null) {
            return order;
        }

        if (syncTask == null) {
            response.put("responseMessage", "Order and SyncTask cannot both be null");
            return null;
        }

        Order resolved = getOrderByAccessionNumber(syncTask.getSyncTask());
        if (resolved == null) {
            String msg = "Order not found for accession number: " + syncTask.getSyncTask();
            log.info(msg);
            response.put("responseMessage", msg);
        }
        return resolved;
    }


    private boolean isViralLoad(Order order) {
        return order.getConcept().getConceptId() == 165412;
    }

    private boolean isEID(Order order) {
        return order.getConcept().getConceptId() == 844;
    }

    private boolean isSuccessful(Integer code, Map<String, Object> results) {
        return code != null && (code == 200 || code == 201) && !"pending".equals(results.get("status"));
    }

    private String safeAccession(Order order) {
        return order != null ? order.getAccessionNumber() : "UNKNOWN";
    }

    private Integer parseInt(Object value) {
        try {
            return value == null ? null : Integer.parseInt(value.toString());
        } catch (Exception e) {
            return null;
        }
    }


    /**
     * @see UgandaEMRSyncService#getOrderByAccessionNumber(String)
     */
    public Order getOrderByAccessionNumber(String accessionNumber) {
        OrderService orderService = Context.getOrderService();
        List list = Context.getAdministrationService().executeSQL(String.format(VIRAL_LOAD_ORDER_QUERY, accessionNumber), true);
        if (list.size() > 0) {
            for (Object o : list) {
                return orderService.getOrder(Integer.parseUnsignedInt(((ArrayList) o).get(0).toString()));
            }
        }
        return null;
    }

    private boolean isOrderSynced(Order order, SyncTaskType syncTaskType) {

        boolean isOrderSynced = true;

        List<SyncTask> allSyncTasks = getSyncTasksByType(syncTaskType);
        List<SyncTask> syncTasks = allSyncTasks.stream().filter(syncTask -> order.getAccessionNumber().equals(syncTask.getSyncTask()) && syncTaskType.equals(syncTask.getSyncTaskType()) && (syncTask.getStatusCode() == 200 || syncTask.getStatusCode() == 201)).collect(Collectors.toList());
        if (syncTasks.size() < 1) {
            isOrderSynced = false;
        }
        return isOrderSynced;
    }

    public List<Order> getOrders() throws IOException, ParseException {
        // Get order IDs using optimized single query
        List<Integer> orderIds = getViralLoadOrderIdsWithAccessionNumbers();

        // Batch fetch all orders in one call instead of N+1 individual queries
        return getOrdersByIds(orderIds);
    }


    private SyncTask sendViralLoadToCPHL(SyncTaskType syncTaskType, String payload, UgandaEMRHttpURLConnection connection, Order order) {
        try {
            // Use sendPostWithRetry for better error handling and automatic retry on transient failures
            // The lenient SSL configuration handles self-signed certificates automatically
            Map<String, Object> syncResponse = connection.sendPostWithRetry(
                    syncTaskType.getUrl(),
                    payload,
                    syncTaskType.getUrlUserName(),
                    syncTaskType.getUrlPassword(),
                    JSON_CONTENT_TYPE,
                    "ViralLoadToCPHL"
            );

            if (syncResponse == null) {
                String errorMessage = "Received null response from CPHL for order: " + order.getAccessionNumber();
                logTransaction(syncTaskType, 500, errorMessage, order.getAccessionNumber(),
                        errorMessage, new Date(), syncTaskType.getUrl(), false, false);
                return getLatestSyncTask(order.getAccessionNumber(), syncTaskType);
            }

            String responseFromCPHLServer = String.format("Response From CPHL Server: %s", syncResponse.get("responseMessage"));
            Map responseType = handleReturnedResponses(order, syncResponse);
            int responseCode = Integer.parseInt(syncResponse.getOrDefault("responseCode", "500").toString());

            // Handle duplicate case with a 400 response
            if (responseCode == 400 && "Duplicate".equalsIgnoreCase(String.valueOf(responseType.get("responseType")))) {
                responseCode = 200;
                responseFromCPHLServer = String.format("Response From CPHL Server: %s", responseType.get("responseMessage"));
            }

            boolean isSuccess = responseCode == 200 || responseCode == 201 || responseCode == 202 || responseCode == 208;
            String accessionNumber = order.getAccessionNumber();
            String url = syncTaskType.getUrl();

            if (isSuccess) {
                for (Order orderToComplete : order.getEncounter().getOrders().stream()
                        .filter(o -> o.isActive() && o.getAccessionNumber() != null)
                        .collect(Collectors.toList())) {
                    if (payload.contains(orderToComplete.getAccessionNumber())) {
                        Context.getOrderService().updateOrderFulfillerStatus(
                                orderToComplete, Order.FulfillerStatus.RECEIVED, responseFromCPHLServer);
                    }
                }
            }

            // Log transaction - this creates/updates SyncTask with statusCode
            logTransaction(syncTaskType, responseCode, responseFromCPHLServer, accessionNumber,
                    responseFromCPHLServer, new Date(), url, false, false);

            // Return the SyncTask that was just created/updated
            return getLatestSyncTask(order.getAccessionNumber(), syncTaskType);

        } catch (Exception e) {
            String errorMessage = "HTTP_POST: ViralLoadToCPHL failed: " + e.getMessage();
            log.error("Failed to sync viral load order: " + order.getAccessionNumber(), e);

            // Log failure - creates SyncTask with statusCode=500
            logTransaction(syncTaskType, 500, errorMessage, order.getAccessionNumber(),
                    errorMessage, new Date(), syncTaskType.getUrl(), false, false);

            // Return the SyncTask that was just created
            SyncTask task = getLatestSyncTask(order.getAccessionNumber(), syncTaskType);
            return task != null ? task : createFailureSyncTask(order, syncTaskType, errorMessage);
        }
    }

    /**
     * Creates a failure SyncTask when one doesn't exist yet.
     * This should rarely happen since logTransaction creates the task, but it's a safety fallback.
     */
    private SyncTask createFailureSyncTask(Order order, SyncTaskType syncTaskType, String errorMessage) {
        SyncTask task = new SyncTask();
        task.setCreator(Context.getUserService().getUser(1));
        task.setSentToUrl(syncTaskType.getUrl());
        task.setSyncTask(order.getAccessionNumber());
        task.setSyncTaskType(syncTaskType);
        task.setStatus(errorMessage);
        task.setStatusCode(500);
        task.setDateSent(new Date());
        task.setRequireAction(false);
        task.setActionCompleted(false);
        return saveSyncTask(task);
    }

    private Map handleReturnedResponses(Order order, Map response) {
        Map responseType = new HashMap<>();
        OrderService orderService = Context.getOrderService();
        try {
            if (response.get("responseCode").equals(400) && response.get("responseMessage").toString().contains("The specimen ID:") && response.get("responseMessage").toString().contains("is not HIE compliant")) {
                closeOrderWithoutDuplication(order);
                responseType.put("responseType", "Not HIE compliant");
                responseType.put("responseMessage", response.get("responseMessage").toString().contains("is not HIE compliant"));
            } else if (response.get("responseCode").equals(400) && response.get("responseMessage").toString().toLowerCase().contains("duplicate")) {
                Context.getOrderService().updateOrderFulfillerStatus(order, Order.FulfillerStatus.RECEIVED, String.valueOf(response.get("responseMessage").toString()));
                responseType.put("responseType", "Duplicate");
                responseType.put("responseMessage", response.get("responseMessage"));
            }
        } catch (Exception e) {
            log.error(e);
            responseType.put("responseMessage", "Failed to handle response for CPHL");
        }

        return responseType;
    }


    private String addResourceToBundle(String resourceString) {

        return resourceString;
    }


    private String processResourceFromOrder(Order order) throws UgandaEMRSyncException {
        String healthCenterIdentifier = "";
        try {
            healthCenterIdentifier = Context.getAdministrationService().getGlobalProperty(GP_DHIS2);
        } catch (Exception e) {
            log.error("Failed to fetch DHIS2 identifier", e);
        }

        SyncFHIRRecord syncFHIRRecord = new SyncFHIRRecord();
        Collection<String> resources = new ArrayList<>();
        String finalCaseBundle = null;

        List<Order> orderList = new ArrayList<>();
        if (order.getEncounter().getOrders().size() > 1 && isConceptAllowedToDuplicateAccessionNumber(order.getConcept().getConceptId())) {

            for (Order orderFromEncounter : order.getEncounter().getOrders().stream().filter(order1 -> order1.getDateStopped() == null).collect(Collectors.toSet())) {
                if (orderFromEncounter.getConcept() != null && isConceptAllowedToDuplicateAccessionNumber(orderFromEncounter.getConcept().getConceptId())) {

                    if (StringUtils.isNotBlank(orderFromEncounter.getAccessionNumber())) {
                        orderList.add(orderFromEncounter);
                    } else {
                        throw new UgandaEMRSyncException(
                                UgandaEMRSyncException.ErrorCode.VALIDATION_ERROR,
                                String.format("Order: %s that is part of this test does not have a barcode or sample Id",
                                        orderFromEncounter.getConcept().getDisplayString())
                        );
                    }
                }
            }
        } else {
            orderList.add(order);
        }

        List<Encounter> encounter = new ArrayList<>();
        encounter.add(order.getEncounter());

        List<PatientIdentifier> patientArrayList = new ArrayList<>();
        patientArrayList.add(order.getPatient().getPatientIdentifier());

        List<Person> personList = new ArrayList<>();
        personList.add(order.getPatient().getPerson());

        String specimenSource = generateSpecimen(order);

        resources.addAll(addSpecimenSource(
                syncFHIRRecord.groupInCaseBundle("ServiceRequest",
                        syncFHIRRecord.getServiceRequestResourceBundle(orderList), "HIV Clinic No."),
                order));

        resources.addAll(syncFHIRRecord.groupInCaseBundle("Encounter",
                syncFHIRRecord.getEncounterResourceBundle(encounter), "HIV Clinic No."));

        resources.addAll(syncFHIRRecord.groupInCaseBundle("Patient",
                syncFHIRRecord.getPatientResourceBundle(null, patientArrayList, null), "HIV Clinic No."));

        resources.addAll(syncFHIRRecord.groupInCaseBundle("Practitioner",
                syncFHIRRecord.getPractitionerResourceBundle(null, encounter, orderList), "HIV Clinic No."));

        resources.addAll(syncFHIRRecord.groupInCaseBundle("Observation",
                syncFHIRRecord.getObservationResourceBundle(null, encounter, personList), "HIV Clinic No."));

        List<Person> relatedPersons = getRelatedPersonsFromOrder(order);
        if (!relatedPersons.isEmpty()) {
            resources.addAll(syncFHIRRecord.groupInCaseBundle("RelatedPerson",
                    syncFHIRRecord.getRelatedPerson(null, relatedPersons, null), "HIV Clinic No."));
        }

        if (specimenSource != null) {
            resources.add(specimenSource);
        }

        if (!resources.isEmpty()
                && StringUtils.isNotBlank(healthCenterIdentifier)
                && StringUtils.isNotBlank(order.getAccessionNumber())) {

            String bundleIdentifier = String.format(
                    FHIR_BUNDLE_IDENTIFIER, "ugandaemr", healthCenterIdentifier, order.getAccessionNumber());

            finalCaseBundle = String.format(
                    FHIR_BUNDLE_CASE_RESOURCE_TRANSACTION_WITH_IDENTIFIER,
                    bundleIdentifier,
                    "[" + String.join(",", resources) + "]");
        }

        return finalCaseBundle;
    }

    private boolean isConceptAllowedToDuplicateAccessionNumber(Integer conceptId) {
        if (conceptId == null) {
            return false;
        }

        String gpValue = Context.getAdministrationService()
                .getGlobalProperty("ugandaemrsync.testReferralValidators");

        if (StringUtils.isBlank(gpValue)) {
            log.warn("Global property ugandaemrsync.testReferralValidators is empty or missing");
            return false;
        }

        try {
            ObjectMapper mapper = new ObjectMapper();
            JsonNode root = mapper.readTree(gpValue);
            JsonNode allowable = root.path("allowableMultiTestInOneBundle");

            if (!allowable.isArray()) {
                log.warn("Missing or invalid 'allowableMultiTestInOneBundle' in testReferralValidators GP");
                return false;
            }

            for (JsonNode node : allowable) {
                String conceptUuid = node.getTextValue();
                Concept concept = Context.getConceptService().getConceptByUuid(conceptUuid);

                if (concept == null) {
                    log.warn("No concept found for UUID: " + conceptUuid);
                    continue;
                }

                if (conceptId.equals(concept.getConceptId())) {
                    return true;
                }
            }
        } catch (Exception e) {
            log.error("Invalid JSON in global property ugandaemrsync.testReferralValidators", e);
        }

        return false;
    }

    private Set<String> getRelatedPersonConceptUuids(String orderConceptUuid) {
        if (StringUtils.isBlank(orderConceptUuid)) {
            return Collections.emptySet();
        }

        String gpValue = Context.getAdministrationService().getGlobalProperty("ugandaemrsync.testReferralValidators");

        if (StringUtils.isBlank(gpValue)) {
            log.warn("Global property ugandaemrsync.testReferralValidators is not configured");
            return Collections.emptySet();
        }

        try {
            JSONObject root = new JSONObject(gpValue);

            if (!root.has("relatedPersonConceptIdentifier")) {
                log.warn("Missing 'relatedPersonConceptIdentifier' in testReferralValidators GP");
                return Collections.emptySet();
            }

            JSONObject relatedPersonConfig = root.getJSONObject("relatedPersonConceptIdentifier");

            if (!relatedPersonConfig.has(orderConceptUuid)) {
                log.debug("No related person identifiers configured for order concept " + orderConceptUuid);
                return Collections.emptySet();
            }

            String codesCsv = relatedPersonConfig.getString(orderConceptUuid);

            return Arrays.stream(codesCsv.split(","))
                    .map(String::trim)
                    .filter(StringUtils::isNotBlank)
                    .map(this::getVLMissingConcept)
                    .filter(Objects::nonNull)
                    .map(Concept::getUuid)
                    .collect(Collectors.toSet());

        } catch (JSONException e) {
            log.error("Invalid JSON in global property ugandaemrsync.testReferralValidators", e);
            return Collections.emptySet();
        }
    }

    private List<Person> getRelatedPersonsFromOrder(Order order) {
        if (order == null || order.getEncounter() == null) {
            return Collections.emptyList();
        }

        Set<String> relatedConceptUuids = getRelatedPersonConceptUuids(order.getConcept().getUuid());
        if (relatedConceptUuids.isEmpty()) {
            return Collections.emptyList();
        }

        PatientService patientService = Context.getPatientService();

        return order.getEncounter()
                .getAllObs(false)
                .stream()
                .filter(obs -> obs.getConcept() != null)
                .filter(obs -> relatedConceptUuids.contains(obs.getConcept().getUuid()))
                .map(Obs::getValueText)
                .filter(StringUtils::isNotBlank)
                .flatMap(identifier ->
                        patientService
                                .getPatientIdentifiers(identifier, null, null, null, false)
                                .stream()
                )
                .map(pi -> pi.getPatient().getPerson())
                .distinct()
                .collect(Collectors.toList());
    }


    private Collection<String> addSpecimenSource(Collection<String> serviceRequests, Order order) {
        TestOrder testOrder = (TestOrder) order;
        Collection<String> serviceRequestList = new ArrayList<>();
        for (String serviceRequest : serviceRequests) {
            if (testOrder.getAccessionNumber() != null) {
                JSONObject jsonObject = new JSONObject(serviceRequest);

                jsonObject.getJSONObject("resource").put("specimen", new JSONArray(String.format("[{\"reference\":\"Specimen/%s\"}]", testOrder.getAccessionNumber())));
                serviceRequestList.add(jsonObject.toString());
            } else {
                serviceRequestList.add(serviceRequest);
            }
        }
        return serviceRequestList;
    }

    private Collection<String> addBundleIdentification(Collection<String> serviceRequests, Order order) {
        TestOrder testOrder = (TestOrder) order;
        Collection<String> serviceRequestList = new ArrayList<>();
        for (String serviceRequest : serviceRequests) {
            if (testOrder.getAccessionNumber() != null) {
                JSONObject jsonObject = new JSONObject(serviceRequest);

                jsonObject.getJSONObject("resource").put("specimen", new JSONArray(String.format("[{\"reference\":\"Specimen/%s\"}]", testOrder.getAccessionNumber())));
                serviceRequestList.add(jsonObject.toString());
            } else {
                serviceRequestList.add(serviceRequest);
            }
        }
        return serviceRequestList;
    }

    /**
     * Extracts the patient_id field from the response map's "data" object (if present).
     */
    private String extractPatientIdFromResponse(Map<String, Object> response) {
        try {
            JSONObject json = new JSONObject(response);
            if (json.has("data")) {
                JSONObject data = json.getJSONObject("data");
                return data.getJSONObject("patient").optString("id", "").trim();
            }
        } catch (Exception e) {
            log.warn("Failed to extract patient ID from response.", e);
        }
        return "";
    }

    /**
     * Updates or adds an OPD number identifier to the patient, based on the external system ID.
     */
    private void updatePatientOPDNumber(String internalPatientId, String externalPatientId) {
        PatientService patientService = Context.getPatientService();
        PatientIdentifierType opdIdentifierType = patientService.getPatientIdentifierTypeByUuid(OPD_IDENTIFIER_TYPE_UUID);

        // Retrieve the patient using the internal patient identifier UUID
        Patient patient = patientService.getPatientIdentifierByUuid(internalPatientId).getPatient();

        if (patient == null || opdIdentifierType == null) return;

        PatientIdentifier existingOPD = patient.getPatientIdentifier(opdIdentifierType);

        if (existingOPD != null) {
            if (!existingOPD.getIdentifier().contains("UG-")) {
                existingOPD.setIdentifier(externalPatientId);
                patient.addIdentifier(existingOPD);
            }
        } else {
            PatientIdentifier newIdentifier = new PatientIdentifier();
            newIdentifier.setIdentifierType(opdIdentifierType);
            newIdentifier.setIdentifier(externalPatientId);
            patient.addIdentifier(newIdentifier);
        }

        patientService.savePatient(patient);
    }


    /**
     * Fetches the product catalog from the eAFYA API based on the given SyncTaskType configuration.
     *
     * <p>This method uses the URL, username, and password from the SyncTaskType to make an authenticated
     * HTTP GET request to the eAFYA product list endpoint, then parses the response into a JSONArray.</p>
     *
     * @param syncTaskType The synchronization task type containing connection details to eAFYA.
     * @return A JSONArray containing the product catalog data retrieved from eAFYA.
     * @throws RuntimeException if the request fails or an error occurs while processing the response.
     */
    private JSONArray getProductCatalogFromEAFYA(SyncTaskType syncTaskType) {
        JSONArray eAFYAProductList = new JSONArray();
        String apiEndpoint = Context.getAdministrationService().getGlobalProperty(MODULE_ID + ".eafya.GetProductList");
        String fullUrl = syncTaskType.getUrl() + apiEndpoint;

        UgandaEMRHttpURLConnection httpConnection = new UgandaEMRHttpURLConnection();

        try {
            Map<String, Object> response = httpConnection.getByWithBasicAuth(
                    fullUrl,
                    syncTaskType.getUrlUserName(),
                    syncTaskType.getUrlPassword(),
                    "String"
            );

            int responseCode = Integer.parseInt(response.get("responseCode").toString());
            if (responseCode == 200 || responseCode == 201) {
                eAFYAProductList = new JSONArray(response.get("result").toString());
            } else {
                log.warn("Received unexpected response code: " + responseCode + " from URL: " + fullUrl);
            }

        } catch (Exception e) {
            log.error("Failed to fetch product catalog from eAFYA", e);
            throw new RuntimeException("Error while fetching product catalog from eAFYA", e);
        }

        return eAFYAProductList;
    }

    public boolean validateTestFHIRBundle(String bundleJson, String orderConceptUuid) {
        List<String> targetCodes = getTargetCodes(orderConceptUuid);
        Set<String> foundCodes = new HashSet<>();

        FhirContext ctx = FhirContext.forR4();
        IParser parser = ctx.newJsonParser();
        Bundle bundle = null;

        try {
            bundle = parser.parseResource(Bundle.class, bundleJson);

            for (Bundle.BundleEntryComponent entry : bundle.getEntry()) {
                if (entry.getResource() instanceof Observation) {
                    Observation obs = (Observation) entry.getResource();
                    for (Coding coding : obs.getCode().getCoding()) {
                        if (targetCodes.contains(coding.getCode())) {
                            foundCodes.add(coding.getCode());
                        }
                    }
                }
            }
        } catch (Exception exception) {
            log.error(exception);
        }

        return foundCodes.containsAll(targetCodes);
    }

    private List<String> getTargetCodes(String orderConceptUuid) {
        List<String> targetCodes = new ArrayList<>();
        String testReferralValidators = Context.getAdministrationService().getGlobalProperty("ugandaemrsync.testReferralValidators");
        JSONObject testReferralValidatorsObject = new JSONObject(testReferralValidators);

        try {
            targetCodes = Arrays.asList(testReferralValidatorsObject.getJSONObject("testValidators").getString(orderConceptUuid).split(","));
        } catch (Exception exception) {
            log.error(exception.getMessage());
        }

        return targetCodes;
    }


    public String getMissingVLFHIRCodesAsString(String bundleJson, String orderConceptUuid) {
        List<String> targetCodes = getTargetCodes(orderConceptUuid);

        Set<String> foundCodes = new HashSet<>();

        FhirContext ctx = FhirContext.forR4();
        IParser parser = ctx.newJsonParser();
        Bundle bundle = null;
        List<String> missingCodes = new ArrayList<>();
        try {
            bundle = parser.parseResource(Bundle.class, bundleJson);

            for (Bundle.BundleEntryComponent entry : bundle.getEntry()) {
                if (entry.getResource() instanceof Observation) {
                    Observation obs = (Observation) entry.getResource();
                    for (Coding coding : obs.getCode().getCoding()) {
                        if (targetCodes.contains(coding.getCode())) {
                            foundCodes.add(coding.getCode());
                        }
                    }
                }
            }

            // Identify missing codes

            for (String code : targetCodes) {
                if (!foundCodes.contains(code)) {

                    Concept concept = getVLMissingConcept(code);
                    if (concept != null) {
                        missingCodes.add(concept.getName().getName());
                    } else {
                        missingCodes.add(code);
                    }
                }
            }
        } catch (Exception exception) {
            log.error(exception);
        }
        return missingCodes.stream().collect(Collectors.joining(","));
    }

    public Concept getVLMissingConcept(String code) {
        if (StringUtils.isBlank(code)) {
            return null;
        }

        ConceptService conceptService = Context.getConceptService();

        Concept concept = conceptService.getConceptByMapping(code, "LOINC");
        if (concept != null) {
            return concept;
        }

        concept = conceptService.getConceptByMapping(code, "UNHLS");
        if (concept != null) {
            return concept;
        }

        return conceptService.getConceptByMapping(code, "SNOMED");
    }


    public boolean isValidCPHLBarCode(String accessionNumber) {
        if (StringUtils.isBlank(accessionNumber)) {
            return false;
        }

        accessionNumber = accessionNumber.trim();

        // Ensure barcode is numeric (without risking integer overflow)
        if (!accessionNumber.matches("\\d+")) {
            return false;
        }

        String minLengthGp = Context.getAdministrationService()
                .getGlobalProperty("ugandaemrsync.minimumCPHLBarCodeLength");

        if (StringUtils.isBlank(minLengthGp)) {
            return false;
        }

        int minimumCPHLBarCodeLength;
        try {
            minimumCPHLBarCodeLength = Integer.parseInt(minLengthGp);
        } catch (NumberFormatException e) {
            return false;
        }

        return accessionNumber.length() >= minimumCPHLBarCodeLength;
    }


    public List<Concept> getReferralOrderConcepts() {
        List<Concept> referralOrderConceptList = new ArrayList<>();

        String conceptIds = Context.getAdministrationService().getGlobalProperty("ugandaemrsync.cphlReferralOrderConceptIds");

        if (conceptIds != null && !conceptIds.trim().isEmpty()) {
            List<String> referralOrderConceptIDs = Arrays.asList(conceptIds.split(","));

            for (String conceptId : referralOrderConceptIDs) {
                conceptId = conceptId.trim();
                if (!conceptId.isEmpty()) {
                    Concept concept = Context.getConceptService().getConcept(conceptId);
                    if (concept != null) {
                        referralOrderConceptList.add(concept);
                    }
                }
            }
        }

        return referralOrderConceptList;
    }

    @Override
    public List<Order> getReferralOrders(String activatedOnOrAfterDate, String fulfillerStatus) {
        try {
            // Get referral concepts for filtering
            List<Concept> concepts = getReferralOrderConcepts();
            if (concepts.isEmpty()) {
                log.warn("No referral order concepts configured");
                return new ArrayList<>();
            }

            List<Integer> conceptIds = concepts.stream()
                    .map(Concept::getConceptId)
                    .collect(Collectors.toList());

            // Parse optional date filter
            Date activatedDate = null;
            if (activatedOnOrAfterDate != null && !activatedOnOrAfterDate.trim().isEmpty()) {
                try {
                    activatedDate = getDateFromString(activatedOnOrAfterDate, "yyyy-MM-dd");
                } catch (Exception e) {
                    log.warn("Invalid date format: " + activatedOnOrAfterDate);
                }
            }

            // Call DAO to get orders directly (single query, no N+1)
            return dao.getReferralOrders(
                    conceptIds,
                    CARE_SETTING_UUID_OPD,
                    ORDER_TYPE_TEST_UUID,
                    activatedDate,
                    fulfillerStatus
            );

        } catch (Exception e) {
            log.error("Error getting referral orders", e);
            return new ArrayList<>();
        }
    }

    @Override
    public List<Integer> getPatientsByOrderTypeAndDate(Integer orderTypeId, Date dateFrom) {
        return dao.getPatientsByOrderTypeAndDate(orderTypeId, dateFrom);
    }

    @Override
    public List<Integer> getPatientsByIdentifierTypeExcludingProfile(Integer identifierTypeId, Integer profileId) {
        return dao.getPatientsByIdentifierTypeExcludingProfile(identifierTypeId, profileId);
    }

    @Override
    public List<Integer> getPatientsByCohortType(String cohortTypeUuid) {
        return dao.getPatientsByCohortType(cohortTypeUuid);
    }

    @Override
    public List<Integer> getViralLoadOrderIdsWithAccessionNumbers() {
        // Get the configured days boundary from global properties
        SyncGlobalProperties syncGlobalProperties = new SyncGlobalProperties();
        String daysString = syncGlobalProperties.getGlobalProperty(GP_VIRAL_LOAD_SYNC_DAYS_BOUNDARY);
        int days = 90; // Default to 90 days if not configured
        if (daysString != null && !daysString.isEmpty()) {
            try {
                days = Integer.parseInt(daysString);
            } catch (NumberFormatException e) {
                // If parsing fails, use default
                days = 90;
            }
        }
        return dao.getViralLoadOrderIdsWithAccessionNumbers(days);
    }

    /**
     * Get viral load orders with custom days boundary
     * @param days Number of days to look back for orders
     * @return list of Order IDs for viral load orders with accession numbers
     */
    public List<Integer> getViralLoadOrderIdsWithAccessionNumbers(int days) {
        return dao.getViralLoadOrderIdsWithAccessionNumbers(days);
    }

    @Override
    public List<org.openmrs.Order> getOrdersByIds(List<Integer> orderIds) {
        return dao.getOrdersByIds(orderIds);
    }

    // ===========================
    // FHIR PROFILE SCHEDULING METHODS
    // ===========================

    @Override
    public List<SyncFhirProfile> getScheduledProfiles() {
        List<SyncFhirProfile> allProfiles = getAllSyncFhirProfile();
        List<SyncFhirProfile> scheduledProfiles = new ArrayList<>();
        for (SyncFhirProfile profile : allProfiles) {
            if (profile.getScheduleEnabled() != null && profile.getScheduleEnabled()) {
                scheduledProfiles.add(profile);
            }
        }
        return scheduledProfiles;
    }

    @Override
    public List<SyncFhirProfile> getProfilesByScheduleType(String scheduleType) {
        List<SyncFhirProfile> allProfiles = getAllSyncFhirProfile();
        List<SyncFhirProfile> matchingProfiles = new ArrayList<>();
        for (SyncFhirProfile profile : allProfiles) {
            if (scheduleType.equals(profile.getScheduleType())) {
                matchingProfiles.add(profile);
            }
        }
        return matchingProfiles;
    }

    @Override
    public List<SyncFhirProfile> getProfilesByTaskGroup(String taskGroup) {
        List<SyncFhirProfile> allProfiles = getAllSyncFhirProfile();
        List<SyncFhirProfile> matchingProfiles = new ArrayList<>();
        for (SyncFhirProfile profile : allProfiles) {
            if (taskGroup.equals(profile.getTaskGroup())) {
                matchingProfiles.add(profile);
            }
        }
        return matchingProfiles;
    }

    @Override
    public void executeProfile(Integer profileId) {
        throw new UnsupportedOperationException("Use GenericFhirProfileSchedulerTask to execute profiles");
    }

    @Override
    public void executeProfileByName(String profileName) {
        throw new UnsupportedOperationException("Use GenericFhirProfileSchedulerTask to execute profiles");
    }

    @Override
    public void executeProfilesByGroup(String groupName) {
        throw new UnsupportedOperationException("Use GenericFhirProfileSchedulerTask to execute profiles");
    }

    @Override
    public void enableProfileSchedule(Integer profileId) {
        SyncFhirProfile profile = getSyncFhirProfileById(profileId);
        if (profile != null) {
            profile.setScheduleEnabled(true);
            saveSyncFhirProfile(profile);
        }
    }

    @Override
    public void disableProfileSchedule(Integer profileId) {
        SyncFhirProfile profile = getSyncFhirProfileById(profileId);
        if (profile != null) {
            profile.setScheduleEnabled(false);
            saveSyncFhirProfile(profile);
        }
    }

    @Override
    public List<SyncFhirProfile> getRunningProfiles() {
        List<SyncFhirProfile> allProfiles = getAllSyncFhirProfile();
        List<SyncFhirProfile> runningProfiles = new ArrayList<>();
        for (SyncFhirProfile profile : allProfiles) {
            if ("RUNNING".equals(profile.getLastExecutionStatus())) {
                runningProfiles.add(profile);
            }
        }
        return runningProfiles;
    }

    @Override
    public List<SyncFhirProfile> getFailedProfiles() {
        List<SyncFhirProfile> allProfiles = getAllSyncFhirProfile();
        List<SyncFhirProfile> failedProfiles = new ArrayList<>();
        for (SyncFhirProfile profile : allProfiles) {
            if ("FAILED".equals(profile.getLastExecutionStatus())) {
                failedProfiles.add(profile);
            }
        }
        return failedProfiles;
    }

    // ===========================
    // EXECUTION HISTORY METHODS
    // ===========================

    @Override
    public List<org.openmrs.module.ugandaemrsync.model.SyncFhirProfileExecutionHistory> getExecutionHistory(Integer profileId) {
        SyncFhirProfile profile = getSyncFhirProfileById(profileId);
        if (profile != null) {
            org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao historyDao =
                Context.getRegisteredComponents(org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao.class).get(0);
            return historyDao.getExecutionHistoryByProfile(profile);
        }
        return new ArrayList<>();
    }

    @Override
    public List<org.openmrs.module.ugandaemrsync.model.SyncFhirProfileExecutionHistory> getExecutionHistory(Integer profileId, int limit, int offset) {
        SyncFhirProfile profile = getSyncFhirProfileById(profileId);
        if (profile != null) {
            org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao historyDao =
                Context.getRegisteredComponents(org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao.class).get(0);
            return historyDao.getExecutionHistoryByProfile(profile, limit, offset);
        }
        return new ArrayList<>();
    }

    @Override
    public List<org.openmrs.module.ugandaemrsync.model.SyncFhirProfileExecutionHistory> getRecentExecutions(int limit) {
        org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao historyDao =
            Context.getRegisteredComponents(org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao.class).get(0);
        return historyDao.getRecentExecutions(limit);
    }

    @Override
    public List<org.openmrs.module.ugandaemrsync.model.SyncFhirProfileExecutionHistory> getFailedExecutions(int limit) {
        org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao historyDao =
            Context.getRegisteredComponents(org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao.class).get(0);
        return historyDao.getFailedExecutions(limit);
    }

    @Override
    public org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao.ExecutionStatistics getExecutionStats(Integer profileId) {
        SyncFhirProfile profile = getSyncFhirProfileById(profileId);
        if (profile != null) {
            org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao historyDao =
                Context.getRegisteredComponents(org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao.class).get(0);
            return historyDao.getExecutionStatistics(profile);
        }
        return new org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao.ExecutionStatistics();
    }

    @Override
    public org.openmrs.module.ugandaemrsync.model.SyncFhirProfileExecutionHistory saveExecutionHistory(
            org.openmrs.module.ugandaemrsync.model.SyncFhirProfileExecutionHistory history) {
        org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao historyDao =
            Context.getRegisteredComponents(org.openmrs.module.ugandaemrsync.api.dao.SyncFhirProfileExecutionHistoryDao.class).get(0);
        return historyDao.saveOrUpdate(history);
    }

    /**
     * Get the most recent SyncTask for a given accession number and sync task type.
     *
     * @param accessionNumber The order's accession number
     * @param syncTaskType The sync task type
     * @return The most recent SyncTask, or null if none exists
     */
    private SyncTask getLatestSyncTask(String accessionNumber, SyncTaskType syncTaskType) {
        if (accessionNumber == null || syncTaskType == null) {
            return null;
        }
        List<SyncTask> tasks = getSyncTasksBySyncTaskId(accessionNumber);
        return tasks.stream()
                .filter(t -> syncTaskType.equals(t.getSyncTaskType()))
                .max(java.util.Comparator.comparing(SyncTask::getDateSent))
                .orElse(null);
    }

    /**
     * Check if a status code indicates success.
     *
     * @param statusCode The HTTP status code
     * @return true if the status code indicates success (200, 201, 202, or 208)
     */
    private boolean isSuccessStatusCode(Integer statusCode) {
        return statusCode != null &&
               (statusCode == 200 || statusCode == 201 || statusCode == 202 || statusCode == 208);
    }
}


