package org.spin.pos.service.customer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.adempiere.core.domains.models.I_C_BPartner;
import org.adempiere.core.domains.models.I_C_POS;
import org.adempiere.exceptions.AdempiereException;
import org.compiere.model.MBPartnerLocation;
import org.compiere.model.MColumn;
import org.compiere.model.MCountry;
import org.compiere.model.MLocation;
import org.compiere.model.MTable;
import org.compiere.model.MUser;
import org.compiere.model.PO;
import org.compiere.model.POInfo;
import org.compiere.model.Query;
import org.compiere.util.Env;
import org.compiere.util.Util;
import org.spin.backend.grpc.pos.AddressRequest;
import org.spin.pos.util.ColumnsAdded;
import org.spin.service.grpc.util.value.ValueManager;

import com.google.protobuf.Value;

public class CustomerUtil {

	/**
	 * 
	 * @param businessPartnerLocation
	 * @param transactionName
	 * @return
	 * @return MUser
	 */
	public static MUser getOfBusinessPartnerLocation(MBPartnerLocation businessPartnerLocation, String transactionName) {
		return new Query(
			businessPartnerLocation.getCtx(),
			MUser.Table_Name,
			"C_BPartner_Location_ID = ?",
			transactionName
		)
			.setParameters(businessPartnerLocation.getC_BPartner_Location_ID())
			.first()
		;
	}


	/**
	 * Get reference from column name and table
	 * @param tableId
	 * @param columnName
	 * @return
	 */
	private static int getReferenceId(int tableId, String columnName) {
		MColumn column = MTable.get(Env.getCtx(), tableId).getColumn(columnName);
		if(column == null) {
			return -1;
		}
		return column.getAD_Reference_ID();
	}

	/**
	 * Set additional attributes
	 * @param entity
	 * @param attributes
	 * @return void
	 */
	public static void setAdditionalAttributes(PO entity, Map<String, Value> attributes) {
		if(attributes != null) {
			attributes.keySet().forEach(key -> {
				Value attribute = attributes.get(key);
				int referenceId = getReferenceId(entity.get_Table_ID(), key);
				Object value = null;
				if(referenceId > 0) {
					value = ValueManager.getObjectFromProtoValue(
						attribute,
						referenceId
					);
				} 
				if(value == null) {
					value = ValueManager.getObjectFromProtoValue(
						attribute
					);
				}
				entity.set_ValueOfColumn(key, value);
			});
		}
	}

	/**	POS Business Partner Template table	*/
	public static final String TABLE_NAME_POS_BP_TEMPLATE = "C_POSBPTemplate";

	/**
	 * Has the POS any active Business Partner Template with mandatory address.
	 * The customer does not keep the template used to create it, so the addresses edited
	 * from the POS are validated when any template of the POS requires the address.
	 * It is false when the table or the IsAddressMandatory column does not exist (migration not applied).
	 * @param posId
	 * @return
	 */
	public static boolean isAddressMandatoryOnPOS(int posId) {
		if (posId <= 0) {
			return false;
		}
		int tableId = MTable.getTable_ID(TABLE_NAME_POS_BP_TEMPLATE);
		if (tableId <= 0) {
			return false;
		}
		POInfo posTemplateInfo = POInfo.getPOInfo(Env.getCtx(), tableId);
		if (posTemplateInfo == null || posTemplateInfo.getColumnIndex(ColumnsAdded.COLUMNNAME_IsAddressMandatory) < 0) {
			return false;
		}
		return new Query(
			Env.getCtx(),
			TABLE_NAME_POS_BP_TEMPLATE,
			I_C_POS.COLUMNNAME_C_POS_ID + " = ? AND " + ColumnsAdded.COLUMNNAME_IsAddressMandatory + " = 'Y'",
			null
		)
			.setParameters(posId)
			.setClient_ID()
			.setOnlyActiveRecords(true)
			.match()
		;
	}

	/**
	 * Get the active POS Business Partner Template of a business partner for a POS
	 * @param posId
	 * @param businessPartnerId
	 * @return PO or null when it does not exist
	 */
	public static PO getPOSCustomerTemplate(int posId, int businessPartnerId) {
		if (posId <= 0 || businessPartnerId <= 0) {
			return null;
		}
		if (MTable.getTable_ID(TABLE_NAME_POS_BP_TEMPLATE) <= 0) {
			return null;
		}
		return new Query(
			Env.getCtx(),
			TABLE_NAME_POS_BP_TEMPLATE,
			I_C_POS.COLUMNNAME_C_POS_ID + " = ? AND " + I_C_BPartner.COLUMNNAME_C_BPartner_ID + " = ?",
			null
		)
			.setParameters(posId, businessPartnerId)
			.setClient_ID()
			.setOnlyActiveRecords(true)
			.first()
		;
	}

	/**
	 * Is the address mandatory for customers created with this POS Business Partner Template
	 * @param posCustomerTemplate
	 * @return true when the column exists and is checked
	 */
	public static boolean isAddressMandatory(PO posCustomerTemplate) {
		if (posCustomerTemplate == null || posCustomerTemplate.get_ColumnIndex(ColumnsAdded.COLUMNNAME_IsAddressMandatory) < 0) {
			return false;
		}
		return posCustomerTemplate.get_ValueAsBoolean(ColumnsAdded.COLUMNNAME_IsAddressMandatory);
	}

	/**	Address captures always mandatory when they are displayed by the country: address 1, city and region	*/
	private static final List<String> FIXED_MANDATORY_CAPTURES = Arrays.asList("A1", "C", "R");
	/**	Address captures entered as text	*/
	private static final List<String> TEXT_CAPTURES = Arrays.asList("A1", "A2", "A3", "A4", "C", "P", "A");
	/**	Captures displayed when the country has no capture sequence	*/
	private static final String DEFAULT_CAPTURE_SEQUENCE = "@A1@ @A2@ @A3@ @A4@ @C@ @R@ @P@ @A@ @CO@";
	/**	Capture of sequence, e.g. "@A1@" or "@A1!@" (mandatory)	*/
	private static final Pattern CAPTURE_PATTERN = Pattern.compile("@([A-Z0-9]+)(!?)@");

	/**
	 * Get the captures displayed by the country (key) and if they are marked as mandatory with "!" (value)
	 * @param country
	 * @return ordered map capture -> is mandatory
	 */
	private static Map<String, Boolean> getCountryCaptures(MCountry country) {
		String captureSequence = country.getCaptureSequence();
		if (Util.isEmpty(captureSequence, true)) {
			captureSequence = DEFAULT_CAPTURE_SEQUENCE;
		}
		Map<String, Boolean> captures = new LinkedHashMap<>();
		Matcher matcher = CAPTURE_PATTERN.matcher(captureSequence);
		while (matcher.find()) {
			String capture = matcher.group(1);
			if ("R".equals(capture) && !country.isHasRegion()) {
				// region is not displayed when the country does not use regions
				continue;
			}
			captures.put(capture, !Util.isEmpty(matcher.group(2)));
		}
		return captures;
	}

	/**
	 * Has value the capture on the address request
	 * @param address
	 * @param capture
	 * @return
	 */
	private static boolean isFilledCapture(AddressRequest address, String capture) {
		switch (capture) {
			case "A1":
				return !Util.isEmpty(address.getAddress1(), true);
			case "A2":
				return !Util.isEmpty(address.getAddress2(), true);
			case "A3":
				return !Util.isEmpty(address.getAddress3(), true);
			case "A4":
				return !Util.isEmpty(address.getAddress4(), true);
			case "C":
				return address.getCityId() > 0 || !Util.isEmpty(address.getCityName(), true);
			case "R":
				return address.getRegionId() > 0;
			case "P":
				return !Util.isEmpty(address.getPostalCode(), true);
			case "A":
				return !Util.isEmpty(address.getPostalCodeAdditional(), true);
			case "CO":
				return address.getCountryId() > 0;
			default:
				return true;
		}
	}

	/**
	 * Get the label of the capture to show it on the error message
	 * @param country
	 * @param capture
	 * @return
	 */
	private static String getCaptureLabel(MCountry country, String capture) {
		switch (capture) {
			case "A1":
				return "@Address1@";
			case "A2":
				return "@Address2@";
			case "A3":
				return "@Address3@";
			case "A4":
				return "@Address4@";
			case "C":
				return "@City@";
			case "R":
				// use the region name of the country (e.g. "Departamento") when it is defined
				if (!Util.isEmpty(country.getRegionName(), true)) {
					return country.getRegionName();
				}
				return "@C_Region_ID@";
			case "P":
				return "@Postal@";
			case "A":
				return "@Postal_Add@";
			default:
				return "@C_Country_ID@";
		}
	}

	/**
	 * Has value the capture on the location
	 * @param location
	 * @param capture
	 * @return
	 */
	private static boolean isFilledCapture(MLocation location, String capture) {
		switch (capture) {
			case "A1":
				return !Util.isEmpty(location.getAddress1(), true);
			case "A2":
				return !Util.isEmpty(location.getAddress2(), true);
			case "A3":
				return !Util.isEmpty(location.getAddress3(), true);
			case "A4":
				return !Util.isEmpty(location.getAddress4(), true);
			case "C":
				return location.getC_City_ID() > 0 || !Util.isEmpty(location.getCity(), true);
			case "R":
				return location.getC_Region_ID() > 0;
			case "P":
				return !Util.isEmpty(location.getPostal(), true);
			case "A":
				return !Util.isEmpty(location.getPostal_Add(), true);
			case "CO":
				return location.getC_Country_ID() > 0;
			default:
				return true;
		}
	}

	/**
	 * Validate the mandatory address data based on the capture sequence of its country:
	 * - country, the captures marked as mandatory ("!") and the displayed address 1, city and region (if the country uses regions) are mandatory;
	 * - when the country does not display address 1, city or region: at least one displayed text field;
	 * - when the country does not display text fields either: at least one displayed field besides the country.
	 * @param countryId
	 * @param isFilled capture -> has value
	 * @throws AdempiereException with the missing fields
	 */
	private static void validateMandatoryAddress(int countryId, Predicate<String> isFilled) {
		if (countryId <= 0) {
			throw new AdempiereException("@C_Location_ID@ - @FillMandatory@@C_Country_ID@");
		}
		MCountry country = MCountry.get(Env.getCtx(), countryId);
		if (country == null || country.getC_Country_ID() <= 0) {
			throw new AdempiereException("@C_Country_ID@ @NotFound@");
		}
		Map<String, Boolean> captures = getCountryCaptures(country);
		List<String> missingFields = new ArrayList<>();
		captures.forEach((capture, isMarkedMandatory) -> {
			boolean isMandatory = isMarkedMandatory || FIXED_MANDATORY_CAPTURES.contains(capture);
			if (isMandatory && !isFilled.test(capture)) {
				missingFields.add(getCaptureLabel(country, capture));
			}
		});
		boolean isDisplayedFixedCapture = captures.keySet().stream()
			.anyMatch(FIXED_MANDATORY_CAPTURES::contains);
		if (missingFields.isEmpty() && !isDisplayedFixedCapture) {
			// at least one displayed text field, or at least one displayed field besides the country
			List<String> optionalCaptures = captures.keySet().stream()
				.filter(TEXT_CAPTURES::contains)
				.collect(Collectors.toList());
			if (optionalCaptures.isEmpty()) {
				optionalCaptures = captures.keySet().stream()
					.filter(capture -> !"CO".equals(capture))
					.collect(Collectors.toList());
			}
			boolean isAnyFilled = optionalCaptures.isEmpty()
				|| optionalCaptures.stream().anyMatch(isFilled);
			if (!isAnyFilled) {
				// e.g. "Localización / Dirección - Llenar campos obligatorios: Dirección 2 / Código Postal"
				String fields = optionalCaptures.stream()
					.map(capture -> getCaptureLabel(country, capture))
					.collect(Collectors.joining(" / "));
				throw new AdempiereException("@C_Location_ID@ - @FillMandatory@" + fields);
			}
		}
		if (!missingFields.isEmpty()) {
			// e.g. "Localización / Dirección - Llenar campos obligatorios: Dirección 1, Ciudad, Departamento"
			throw new AdempiereException(
				"@C_Location_ID@ - @FillMandatory@" + String.join(", ", missingFields)
			);
		}
	}

	/**
	 * Validate the addresses of a customer created with a POS template that requires the address
	 * @see #validateMandatoryAddress(int, Predicate)
	 * @param addresses
	 * @throws AdempiereException with the missing fields
	 */
	public static void validateMandatoryAddresses(List<AddressRequest> addresses) {
		if (addresses == null || addresses.isEmpty()) {
			// e.g. "Llenar campos obligatorios: Localización / Dirección"
			throw new AdempiereException("@FillMandatory@ @C_Location_ID@");
		}
		addresses.forEach(address -> {
			validateMandatoryAddress(
				address.getCountryId(),
				capture -> isFilledCapture(address, capture)
			);
		});
	}

	/**
	 * Columns of the location data validated as mandatory address
	 */
	private static final List<String> ADDRESS_DATA_COLUMNS = Arrays.asList(
		MLocation.COLUMNNAME_Address1, MLocation.COLUMNNAME_Address2,
		MLocation.COLUMNNAME_Address3, MLocation.COLUMNNAME_Address4,
		MLocation.COLUMNNAME_City, MLocation.COLUMNNAME_C_City_ID,
		MLocation.COLUMNNAME_C_Region_ID, MLocation.COLUMNNAME_C_Country_ID,
		MLocation.COLUMNNAME_Postal, MLocation.COLUMNNAME_Postal_Add
	);

	/**
	 * Normalize a value of the location to compare it, empty text is the same as null
	 * @param value
	 * @return
	 */
	private static Object normalizeAddressValue(Object value) {
		if (value instanceof String && Util.isEmpty((String) value, true)) {
			return null;
		}
		return value;
	}

	/**
	 * Has changed the address data of the location, a null value replaced by an empty text is not a change
	 * (the POS sends empty text for the address fields without value)
	 * @param location
	 * @return
	 */
	private static boolean isAddressDataChanged(MLocation location) {
		if (location == null) {
			return false;
		}
		return ADDRESS_DATA_COLUMNS.stream().anyMatch(columnName -> {
			Object oldValue = normalizeAddressValue(location.get_ValueOld(columnName));
			Object newValue = normalizeAddressValue(location.get_Value(columnName));
			if (oldValue == null) {
				return newValue != null;
			}
			return !oldValue.equals(newValue);
		});
	}

	/**
	 * Validate the resulting location of a customer address that is updated from the POS,
	 * only when its data changes, so an existing incomplete address does not block other updates
	 * @see #validateMandatoryAddress(int, Predicate)
	 * @param location with the new values, before saving it
	 * @throws AdempiereException with the missing fields
	 */
	public static void validateMandatoryLocation(MLocation location) {
		if (!isAddressDataChanged(location)) {
			return;
		}
		validateMandatoryAddress(
			location.getC_Country_ID(),
			capture -> isFilledCapture(location, capture)
		);
	}

}
